@echo off
rem ============================================================================
rem  stop-pc2-lab.bat  -  shut the PC-2 lab down cleanly, the reverse of
rem  restart-pc2-lab.bat.
rem
rem    0. look for test Jobs still running in the cluster (stop here if there are)
rem    1. ngrok       (the public tunnel; nothing can reach Jenkins from outside)
rem    2. Jenkins     (docker stop, with time to finish writing its files)
rem    3. minikube    (minikube stop: the cluster is paused, not deleted)
rem    4. Docker Desktop, only if you ask for it ("all")
rem
rem  Nothing is deleted: no "minikube delete", no "docker rm", no volume removal.
rem  The Jenkins home, the images loaded into minikube and the Selenium Grid are
rem  all still there when restart-pc2-lab.bat brings it back.
rem
rem  Usage:   stop-pc2-lab.bat           stop ngrok, Jenkins and minikube
rem           stop-pc2-lab.bat all       the same, then quit Docker Desktop too
rem           stop-pc2-lab.bat force     do not stop for running test Jobs
rem           stop-pc2-lab.bat status    only show what is running, change nothing
rem  (the words can be combined:  stop-pc2-lab.bat all force)
rem  Set NO_PAUSE=1 first to skip the final 'press any key' (unattended runs).
rem
rem  Not checked: a Jenkins build that is still compiling inside the Jenkins
rem  container shows up nowhere in the cluster. Look at http://localhost:8080
rem  first if one might be running; stopping Jenkins aborts it.
rem ============================================================================

setlocal EnableExtensions EnableDelayedExpansion
title PC-2 lab stop

rem ------------------------------ settings: change here, not below ------------
rem Seconds Jenkins gets to shut down before Docker kills it.
set "JENKINS_STOP_SECONDS=60"
rem -----------------------------------------------------------------------------

set "MODE=stop"
set "QUIT_DOCKER=0"
set "FORCE=0"
for %%a in (%*) do (
    if /i "%%~a"=="status" set "MODE=status"
    if /i "%%~a"=="all" set "QUIT_DOCKER=1"
    if /i "%%~a"=="force" set "FORCE=1"
)
set "PROBLEMS=0"

echo.
echo ===== PC-2 lab: mode = %MODE% =====
echo.

where docker >nul 2>&1
if errorlevel 1 (
    echo [FAIL] The "docker" command is not on this machine's PATH. Run this on PC-2, where Docker Desktop is installed.
    set /a PROBLEMS+=1
    goto :end
)
if /i "%MODE%"=="status" goto :summary

docker info >nul 2>&1
if errorlevel 1 (
    echo Docker is not running, so Jenkins and minikube are already down. Nothing to stop except ngrok.
    set "DOCKER_DOWN=1"
) else (
    set "DOCKER_DOWN=0"
)

rem ----------------------------------------------- 0. test Jobs still running
echo [0/4] Test Jobs in the cluster
set "ACTIVE_JOBS="
if "!DOCKER_DOWN!"=="0" (
    where minikube >nul 2>&1
    if not errorlevel 1 (
        for /f "usebackq delims=" %%j in (`minikube kubectl -- get jobs -A -o "jsonpath={range .items[?(@.status.active)]}{.metadata.namespace}/{.metadata.name} {end}" 2^>nul`) do set "ACTIVE_JOBS=%%j"
    )
)
if defined ACTIVE_JOBS (
    echo        running right now: !ACTIVE_JOBS!
    if "%FORCE%"=="1" (
        echo        "force" given, stopping anyway
    ) else (
        echo [STOP] A test run is in progress. Stopping now would cut it off. Wait for it to finish, or run
        echo        this again with the word force to stop anyway. Nothing has been stopped.
        set /a PROBLEMS+=1
        goto :end
    )
) else (
    echo        none running
)

rem ------------------------------------------------------------------ 1. ngrok
echo.
echo [1/4] ngrok
tasklist /FI "IMAGENAME eq ngrok.exe" 2>nul | find /I "ngrok.exe" >nul
if errorlevel 1 (
    echo        not running
) else (
    taskkill /IM ngrok.exe /F >nul 2>&1
    if errorlevel 1 (
        echo [WARN] could not stop ngrok; close its window by hand
        set /a PROBLEMS+=1
    ) else (
        echo        stopped
    )
)

rem ----------------------------------------------------------------- 2. Jenkins
echo.
echo [2/4] Jenkins
if "!DOCKER_DOWN!"=="1" goto :minikube
set "RUNNING="
for /f %%i in ('docker ps --filter "name=^/jenkins$" --filter "status=running" -q') do set "RUNNING=%%i"
if not defined RUNNING (
    echo        the jenkins container is not running
) else (
    echo        stopping the jenkins container, up to %JENKINS_STOP_SECONDS% seconds...
    docker stop -t %JENKINS_STOP_SECONDS% jenkins >nul
    if errorlevel 1 (
        echo [WARN] "docker stop jenkins" failed
        set /a PROBLEMS+=1
    ) else (
        echo        stopped ^(its data volume is kept^)
    )
)

rem ---------------------------------------------------------------- 3. minikube
:minikube
echo.
echo [3/4] minikube
if "!DOCKER_DOWN!"=="1" (
    echo        Docker is down, so the cluster is down
    goto :docker
)
where minikube >nul 2>&1
if errorlevel 1 (
    echo [WARN] "minikube" is not on the PATH, skipping
    set /a PROBLEMS+=1
    goto :docker
)
minikube stop
if errorlevel 1 (
    echo [WARN] "minikube stop" reported a problem. The cluster is not deleted; run "minikube status" to see where it is.
    set /a PROBLEMS+=1
)

rem ----------------------------------------------------------- 4. Docker Desktop
:docker
echo.
echo [4/4] Docker Desktop
if not "%QUIT_DOCKER%"=="1" (
    echo        left running ^(add the word all to quit it too^)
    goto :summary
)
if "!DOCKER_DOWN!"=="1" (
    echo        already stopped
    goto :summary
)
docker desktop stop >nul 2>&1
if not errorlevel 1 (
    echo        Docker Desktop stopped
    goto :summary
)
echo        "docker desktop stop" is not available in this version, closing the window instead
taskkill /IM "Docker Desktop.exe" >nul 2>&1
if errorlevel 1 (
    echo [WARN] could not close Docker Desktop; quit it from the tray icon
    set /a PROBLEMS+=1
) else (
    echo        asked Docker Desktop to close
)

rem ----------------------------------------------------------------- summary
:summary
echo.
echo ---- what is still up
tasklist /FI "IMAGENAME eq ngrok.exe" 2>nul | find /I "ngrok.exe" >nul
if errorlevel 1 ( echo ngrok:     stopped ) else ( echo ngrok:     RUNNING )
docker info >nul 2>&1
if errorlevel 1 (
    echo docker:    not running
) else (
    echo docker:    running
    docker ps --format "table {{.Names}}\t{{.Status}}" 2>nul
    echo.
    minikube status 2>nul
)
echo.

:end
echo.
if "%PROBLEMS%"=="0" (
    echo ===== done =====
) else (
    echo ===== done: %PROBLEMS% thing^(s^) need attention, see the [STOP], [FAIL] and [WARN] lines above =====
)
echo.
if not defined NO_PAUSE pause
endlocal
