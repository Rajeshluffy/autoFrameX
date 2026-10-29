@echo off
rem ============================================================================
rem  restart-pc2-lab.bat  -  bring the whole PC-2 lab back after a reboot.
rem
rem  Order matters, each step needs the one before it:
rem    1. Docker Desktop (the Docker daemon)
rem    2. minikube       (a container that Docker runs; the Kubernetes cluster)
rem    3. the cluster    (Selenium Grid, monitoring and the rest come back by themselves)
rem    4. Jenkins        (a container that talks to Docker and to the minikube container)
rem    5. ngrok          (the public tunnel GitHub's webhook calls)
rem    6. a summary of what is up
rem
rem  Safe to run again at any time: every step first checks whether the thing is
rem  already running. It never deletes anything (no "minikube delete", no
rem  "docker rm", no volume removal): the Jenkins home, the images loaded into
rem  minikube and the Grid deployments are left exactly as they are.
rem
rem  Usage:   restart-pc2-lab.bat           start everything that is not running
rem           restart-pc2-lab.bat status    only show what is running, change nothing
rem  Set NO_PAUSE=1 first to skip the final 'press any key' (for Task Scheduler / unattended runs).
rem ============================================================================

setlocal EnableExtensions EnableDelayedExpansion
title PC-2 lab restart

rem ------------------------------ settings: change here, not below ------------
rem Folder holding Jenkins' docker-compose.yml (used only if the "jenkins" container does not exist yet).
set "JENKINS_COMPOSE_DIR=C:\devops\jenkins"
rem Docker Desktop's program, used only when the Docker daemon is not answering.
set "DOCKER_DESKTOP=C:\Program Files\Docker\Docker\Docker Desktop.exe"
rem Extra arguments for "minikube start" (leave empty to reuse the cluster's saved settings).
set "MINIKUBE_START_ARGS="
rem A reserved ngrok domain, e.g. my-name.ngrok-free.app. Empty = ngrok picks a new address
rem every time, and GitHub's webhook must then be pointed at it again (the script prints it).
set "NGROK_DOMAIN="
set "JENKINS_PORT=8080"
set "DOCKER_WAIT_SECONDS=300"
set "JENKINS_WAIT_SECONDS=300"
rem -----------------------------------------------------------------------------

set "MODE=start"
if /i "%~1"=="status" set "MODE=status"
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
where minikube >nul 2>&1
if errorlevel 1 (
    echo [FAIL] The "minikube" command is not on this machine's PATH. Run this on PC-2.
    set /a PROBLEMS+=1
    goto :end
)

if /i "%MODE%"=="status" goto :summary

rem ------------------------------------------------------------------ 1. Docker
echo [1/6] Docker Desktop
docker info >nul 2>&1
if not errorlevel 1 (
    echo        already running
    goto :docker_ready
)
if not exist "%DOCKER_DESKTOP%" (
    echo [FAIL] Docker is not answering and "%DOCKER_DESKTOP%" does not exist. Start Docker Desktop by hand, then run this again.
    set /a PROBLEMS+=1
    goto :summary
)
echo        starting Docker Desktop, this takes a minute or two...
start "" "%DOCKER_DESKTOP%"
set /a waited=0
:wait_docker
docker info >nul 2>&1
if not errorlevel 1 goto :docker_ready
if !waited! GEQ %DOCKER_WAIT_SECONDS% (
    echo [FAIL] Docker did not answer within %DOCKER_WAIT_SECONDS% seconds. Open Docker Desktop and look at its error, then run this again.
    set /a PROBLEMS+=1
    goto :summary
)
ping -n 6 127.0.0.1 >nul
set /a waited+=5
goto :wait_docker
:docker_ready
echo        Docker is answering

rem ---------------------------------------------------------------- 2. minikube
echo.
echo [2/6] minikube
minikube start %MINIKUBE_START_ARGS%
if errorlevel 1 (
    echo [FAIL] "minikube start" failed. Look at the message above. This script does not delete the cluster for you:
    echo        "minikube delete" would lose the images and Selenium Grid inside it. Try "minikube stop" then run this again first.
    set /a PROBLEMS+=1
    goto :jenkins
)

rem ------------------------------------------------------------- 3. the cluster
echo.
echo [3/6] Kubernetes cluster
minikube kubectl -- wait --for=condition=Ready node --all --timeout=180s
if errorlevel 1 (
    echo [WARN] the node is not Ready yet
    set /a PROBLEMS+=1
    goto :jenkins
)
minikube kubectl -- get namespace selenium-grid >nul 2>&1
if errorlevel 1 (
    echo        no selenium-grid namespace here, skipping the Grid check
) else (
    echo        waiting for the Selenium Grid deployments...
    minikube kubectl -- -n selenium-grid wait --for=condition=available deployment --all --timeout=240s
    if errorlevel 1 (
        echo [WARN] the Selenium Grid is not fully available yet; see the pod list at the end
        set /a PROBLEMS+=1
    )
)

rem ----------------------------------------------------------------- 4. Jenkins
:jenkins
echo.
echo [4/6] Jenkins
set "RUNNING="
for /f %%i in ('docker ps --filter "name=^/jenkins$" --filter "status=running" -q') do set "RUNNING=%%i"
if defined RUNNING (
    echo        the jenkins container is already running
    goto :wait_jenkins
)
set "EXISTS="
for /f %%i in ('docker ps -a --filter "name=^/jenkins$" -q') do set "EXISTS=%%i"
if defined EXISTS (
    echo        starting the existing jenkins container
    docker start jenkins
    if errorlevel 1 (
        echo [FAIL] could not start the jenkins container
        set /a PROBLEMS+=1
        goto :ngrok
    )
    goto :wait_jenkins
)
if exist "%JENKINS_COMPOSE_DIR%\docker-compose.yml" (
    echo        no jenkins container yet, creating it from %JENKINS_COMPOSE_DIR%\docker-compose.yml
    pushd "%JENKINS_COMPOSE_DIR%"
    docker compose up -d --build
    set "COMPOSE_RC=!errorlevel!"
    popd
    if not "!COMPOSE_RC!"=="0" (
        echo [FAIL] docker compose failed
        set /a PROBLEMS+=1
        goto :ngrok
    )
    goto :wait_jenkins
)
echo [FAIL] there is no jenkins container and no docker-compose.yml in %JENKINS_COMPOSE_DIR%. Set JENKINS_COMPOSE_DIR at the top of this file.
set /a PROBLEMS+=1
goto :ngrok

:wait_jenkins
echo        waiting for http://localhost:%JENKINS_PORT%/login ...
set /a waited=0
:wait_jenkins_loop
set "CODE=000"
for /f %%c in ('curl -s -o nul -w "%%{http_code}" http://localhost:%JENKINS_PORT%/login 2^>nul') do set "CODE=%%c"
if "!CODE!"=="200" goto :jenkins_up
if "!CODE!"=="403" goto :jenkins_up
if !waited! GEQ %JENKINS_WAIT_SECONDS% (
    echo [FAIL] Jenkins did not answer within %JENKINS_WAIT_SECONDS% seconds ^(last HTTP code !CODE!^). Check: docker logs jenkins
    set /a PROBLEMS+=1
    goto :ngrok
)
ping -n 6 127.0.0.1 >nul
set /a waited+=5
goto :wait_jenkins_loop
:jenkins_up
echo        Jenkins answers ^(HTTP !CODE!^)

rem ------------------------------------------------------------------ 5. ngrok
:ngrok
echo.
echo [5/6] ngrok tunnel to Jenkins
where ngrok >nul 2>&1
if errorlevel 1 (
    echo [WARN] "ngrok" is not on the PATH, so GitHub's webhook cannot reach Jenkins. Install it or add it to PATH.
    set /a PROBLEMS+=1
    goto :summary
)
tasklist /FI "IMAGENAME eq ngrok.exe" 2>nul | find /I "ngrok.exe" >nul
if not errorlevel 1 (
    echo        ngrok is already running
) else (
    if defined NGROK_DOMAIN (
        start "ngrok" /min ngrok http --url=%NGROK_DOMAIN% %JENKINS_PORT%
    ) else (
        start "ngrok" /min ngrok http %JENKINS_PORT%
    )
    echo        started ngrok in a minimised window
    ping -n 6 127.0.0.1 >nul
)
set "NGROK_URL="
for /f "usebackq delims=" %%u in (`powershell -NoProfile -Command "try { (Invoke-RestMethod http://127.0.0.1:4040/api/tunnels).tunnels[0].public_url } catch { '' }"`) do set "NGROK_URL=%%u"
if defined NGROK_URL (
    echo        public address:  !NGROK_URL!
    echo        GitHub webhook:  !NGROK_URL!/github-webhook/
    if not defined NGROK_DOMAIN echo        ^(no reserved domain set: if this address differs from the one in GitHub ^> repo ^> Settings ^> Webhooks, update it there^)
) else (
    echo [WARN] ngrok has not published an address yet. Look at the ngrok window; the usual cause is a missing authtoken ^(ngrok config add-authtoken ...^).
    set /a PROBLEMS+=1
)

rem ----------------------------------------------------------------- 6. summary
:summary
echo.
echo [6/6] What is up
echo ---- containers
docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}" 2>nul
echo.
echo ---- minikube
minikube status 2>nul
echo.
echo ---- pods that are not Running or Completed ^(none listed = all fine^)
minikube kubectl -- get pods -A --field-selector=status.phase^^!=Running,status.phase^^!=Succeeded 2>nul
echo.
echo ---- Selenium Grid
minikube kubectl -- -n selenium-grid get pods 2>nul
echo.

:end
echo.
if "%PROBLEMS%"=="0" (
    echo ===== done: nothing needed attention =====
) else (
    echo ===== done: %PROBLEMS% step^(s^) need attention, see the [FAIL] and [WARN] lines above =====
)
echo.
if not defined NO_PAUSE pause
endlocal
