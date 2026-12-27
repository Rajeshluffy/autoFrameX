# Changelog

All notable changes to autoFrameX. The project has not cut a numbered release yet: everything below is in
`0.0.1-SNAPSHOT`. Entries marked **behaviour change** can make a suite that used to pass fail (or behave
differently); read those before you upgrade. See [RELEASING.md](RELEASING.md) for how a release is cut.

## Unreleased

`devops/check-consumers.ps1` compiles the projects next to this repository that use the framework, against the current
framework, from temporary copies. A framework change that breaks one now shows up before a release, not in the consumer.

**Dependency security.** FreeMarker moves to 2.3.35 (CVE-2026-84939, used by ExtentReports) and Rhino to 1.7.15.1
(CVE-2025-66453, used by the JSON schema validator's `pattern`); core and api declare them directly, so consuming projects get
them too. Two findings are accepted, with reasons, in `dependency-check-suppressions.xml`: an old chart library inside the
ExtentReports report script, and a false match on this framework's own `autoframex-selenium`. The weekly scan had not been
scanning anything: it needs the `NVD_API_KEY` secret, and it now scans all modules into one report.

### Upgrade notes for projects built on autoFrameX

Checked against the projects in this workspace: Leaftaps (smoke suite and edit/delete run green in headless Chrome against the
public demo site), serivcenow (its offline WireMock suite, 8 of 8). GPN, AlfaDOCK and Alfa3DViewer compile and test-compile
against this version but were not run, because they need their own applications and credentials. What a project may need to change:

- **A suite file's `headless` parameter now counts.** It used to be ignored, so `-Dheadless` or the `HEADLESS` variable decided.
  A suite with `<parameter name="headless" value="false"/>` run in CI with `HEADLESS=true` now tries to open a visible Chrome in a
  container. Remove the parameter from suites that CI runs (Leaftaps' `regression.xml` had one) and set it with `-Dheadless` or
  `HEADLESS`. Priority: suite parameter, then `HEADLESS`, then `-Dheadless`, then the project's properties file.
- **Database failures throw.** `DBManager.executeQuery` and `executeUpdate` raise a `FrameworkException` (the `SQLException` is the
  cause) instead of returning `null` after logging, so code that catches `SQLException` and checks for `null` must catch the
  `FrameworkException`, or let the test fail.
- **Configuration is stricter.** A blank value or an unfilled `${...}` counts as unset, a boolean must be `true` or `false`, an
  unknown environment, a missing production URL and a missing or empty data file throw. Each message names the key or file.
- **Performance tests fail on a breached SLA** (`-Dperformance.sla.enforce=false` to only log), and `PerformanceTestBase` starts no
  browser: a test that measures a page calls `openBrowser(url)` first.
- **Cucumber:** the runner's glue must include `com.framework.cucumber.api.base` (that is where `CucumberHooks` is); step classes
  keep extending `CucumberProjectBase`; tag an API-only scenario `@api` to give it no browser.
- **`RequestSpecBuilder.setOauthBasePath` is a deprecated no-op.** The token path is the second argument of `setOAuth`.
- **Library versions moved:** Selenium 4.51, Cucumber 8 (which needs Jackson 3; `autoframex-cucumber` now declares it), REST Assured 6,
  Apache POI 6. A project that pins its own versions of these must match.

### Honest assertions: things that used to pass without checking

- **Behaviour change: an SLA is enforced.** `PerformanceTestBase.measureApi`, `ValidationUtils.assertResponseTime`,
  `PagePerformanceUtils` and the load-test statistics fail the test with an `AssertionError` when the SLA is
  breached, when the call returned an HTTP error status, when the measurement is negative or missing, or when a
  load test had no successful call. Before, a breach was a log line and an error response met any SLA.
  `-Dperformance.sla.enforce=false` restores log-only behaviour while you tune thresholds.
- **Behaviour change: configuration values.** `ConfigResolver` treats a blank value, or a `${...}` placeholder
  that nothing filled in, as *unset* and falls through to the next source (TestNG parameter, environment
  variable, `-D`, default). Booleans are strict: `true` or `false` (any case) only; anything else throws instead
  of silently meaning `false`. An unknown environment, an empty production URL, and a missing or empty data file
  (`DataLibrary`, the account file) throw with a message naming the key or file.
- **The `retryCount` of a test event counts retries.** It was `getCurrentInvocationCount() - 1`, the number of times TestNG had run the
  method: an `invocationCount` of 3 reported 0, 1, 2 retries for a test that was never retried, and a real retry was not seen as
  one. New `RetryCount.of(result)` (core) counts the earlier attempts of the same invocation that TestNG marked as retried.
- **`JsActions.chooseDate` no longer builds its script from the value.** An apostrophe in the value ended the string (a script error)
  and anything else in it ran as JavaScript; the value is now an argument of the script.
- **Page-object elements follow the thread that uses them.** `BasePage` bound its `@FindBy` elements to the browser of the thread
  that built the page, so a page built on one thread and used on another (a field of a class that parallel methods share) drove the
  wrong browser, a page kept from an earlier test drove a browser the pool had given to someone else, and a page could not be built
  before the thread had a browser. Each lookup now uses the browser the calling thread has at that moment.
- **`DataLibrary` keys its cache by the real file and hands out copies.** The key was the file name alone, so the same name under another
  `-DdataDir` returned the first folder's rows, and `users` and `./users` were two entries; the cached arrays were returned as they
  were, so a test that changed a row changed it for every later reader. `readExcelAsAccount` now accepts an absolute path (it put the
  working folder in front of it).
- **`<test>` blocks with different settings no longer share one configuration.** With `parallel="tests"`, two `<test>`s with the
  same `configClass` (a Chrome one and a Firefox one, say) shared one `ConfigManager` context, and each `@BeforeTest` rebuilt it
  for both: the test that started last decided the browser, the URL and the rest for the other, with only a log line to say so.
  `ConfigManager.resolveContextId` now gives each distinct set of settings its own context (the first keeps the plain id, the next
  ones `<id>#2`, `<id>#3`); the same settings always resolve to the same id from every hook and thread, and the name of the test is
  not a setting. **Behaviour change:** the WebDriver pool is keyed by the same id, so a `<test>` with different settings now also gets
  its own pool (and is shut down with the others). A `contextId` parameter is still used as given, for tests that should share one
  context on purpose; those still rebuild on a change, as before.
- **`RetryUtils.CircuitBreaker` lets exactly one trial call through when half open.** It documented "one trial call" but let every
  caller through once the timeout had passed, so a service that was still down took the whole burst; the OPEN to HALF_OPEN step
  was not atomic; a success of a call that began before the breaker opened closed it again; and a trial that ended in an `Error`
  (a failed assertion) was never counted, leaving the breaker half open for good. It is now a locked state machine: one trial
  call, every other call rejected with `CircuitOpenException` while it runs, a failed trial (an `Error` too) re-opens it for a
  full timeout, and the outcome of a call that began before the breaker opened is ignored once it has. **Behaviour change:** a
  threshold below 1 or a negative timeout now throws `IllegalArgumentException` (a threshold of 0 opened on the first failure
  by accident); the timeout is measured on the monotonic clock. Nothing in the framework itself uses the breaker.
- **Each browser downloads into its own folder.** The folder was `downloads/<id of the thread that built the options>`. The
  pool builds all its pre-warmed drivers on its own start-up thread, so they shared one folder and collided on equal file names
  (what the thread id was meant to prevent); a driver is used by whichever thread borrows it, so the id said nothing about who
  downloads into it; a thread running many tests found the earlier tests' files; and thread ids repeat from run to run, so a test
  could find a file left by an earlier run and pass. It is now `downloads/<run>/browser-<n>` (run = start time and process id),
  one per browser, found with the new `SeleniumBase.getDownloadDirectory()` (throws for a browser the framework did not start
  locally, such as a Grid session), and emptied when the pool hands the browser to the next test. **Behaviour change:** code that
  built `downloads/<threadId>` itself must call `getDownloadDirectory()`. Folders of earlier runs are not deleted.
- **A retried test no longer carries its retries into its next invocation.** `RetryEngine` lives as long as the test method and
  TestNG asks it only about failures, so what one invocation used up was never forgotten: a test that failed once and passed on its
  retry left its retry count and last failure behind, and the next invocation (`invocationCount`, a data-provider row, another
  `<test>`), failing the same way, was judged "failed the same way twice" and not retried at all; one that gave up left its count
  at the limit. The state is dropped when an invocation ends (no retry follows, or the new `RetryStateCleaner` listener sees it
  pass; registered through the service file next to `TestAnnotationTransformer`), and the same method on two instances no longer
  shares a count.
- **A file that is not there is never uploaded, and never pasted into a dialog.** `fileUpload` / `fileUploadWithJs` passed the path
  straight to `sendKeys`; a missing file made the browser refuse it, and the refusal sent the upload to the OS-dialog fallback,
  which clicks the control, pastes the path with a Robot and presses Enter in whatever window has focus (a typo in a path could
  type into another application). The path is now checked first: blank, missing, or a folder fails the step naming the path and
  nothing is sent or clicked. A relative path is sent as an absolute one (the browser and the dialog do not share the working
  folder). The OS-dialog fallback itself is unchanged, for a real file the input refuses.
- **No hidden waits from describing an element in a message.** `WaitActions`, `ClickActions` and `TypeActions` built "Element not
  clickable: div[id='x']" before every wait, click and type, success or not: three round trips each, and for a `@FindBy`
  element that is not on the page yet (the case a wait is for) each looked the element up again and blocked for the whole
  implicit wait, so `waitForVisibility` could spend 10 s before it began and a failing click another 10 s after it timed out.
  The message is now built only when the step fails, with the implicit wait switched off (`ElementSupport.describe(driver,
  element)`; a lazy element is named by its locator). New `WaitUtils.waitFor(..., Supplier<String>)`. The page-load and refresh
  failure messages no longer say "JavaScript click failed".
- **Test events carry the environment the run used.** `CorrelationContext` read it once, at class load, from the `ENVIRONMENT` variable
  alone, so a run started with `-Denv=qa` or a suite `environment` / `env` parameter still published `environment: "local"` and a
  dashboard grouped every run together. Each test now starts with the run's environment (`ConfigManager.getEnvironment()`, the
  same answer the URL is routed by). **Behaviour change:** with nothing set the event says `dev`, where the run actually went,
  not `local`. New `CorrelationContext.init(String environment)`; `init()` still works.
- **Failure categories are no longer UNKNOWN for the common cases.** A step reported as failed (`reportStep(..., "fail")`, how most
  framework failures end) is `ASSERTION`. `SocketTimeoutException`, `UnknownHostException`, `java.net.http` timeouts and TLS
  failures are `NETWORK` (only `SocketException` was); `java.util.concurrent.TimeoutException` and Selenium's
  `ScriptTimeoutException` are `TIMEOUT`; a subclass of Selenium's `TimeoutException` or `NoSuchElementException` is recognised
  (the match was on the exact class name); a cause chain that loops back on itself ends as `UNKNOWN` instead of overflowing the
  stack. A failed step is `ASSERTION` whatever made it fail (a missing element, a timeout): it carries no cause to look at.
- **`BASE_URL` no longer beats a suite's `baseUrl` parameter.** `ProjectDirector` read the variable as the environment tier of both
  `url` and `baseUrl`, so a CI agent with `BASE_URL` set sent a suite that named its own `baseUrl` somewhere else. The order is now
  every TestNG parameter (`url`, then `baseUrl`), then `BASE_URL`, then `-Durl` / `-DbaseUrl`, then the environment's URL: the
  same order `DriverPoolManager` already used to open the browser. **Behaviour change** for a run that has both a `baseUrl`
  parameter and `BASE_URL`: the parameter now wins.
- **CSV and TSV cells can be quoted.** `DataLibrary.readCsvData` / `readTsvData` / `readDelimitedData` split every line on every
  delimiter, so `"Smith, John",Paris` came out as three cells with the quotes kept, and the columns after it were shifted. A cell
  that starts with `"` now runs to the closing quote and may hold the delimiter, a line break and `""` for a quote. Unquoted
  files read as before (cells are not trimmed, blank lines are skipped). **Behaviour change:** a quote that is never closed
  throws, naming the file and line, instead of loading a shifted row.
- **Masking covers more.** `EncryptionUtils.maskSensitiveValues` now masks single-quoted values (`password='x'`, SQL
  `WHERE password = 'x'`), the password in `https://user:pw@host`, and the names `passphrase`, `credential(s)`, `cookie`,
  `jsessionid` and `sessionid`. A value that contains a comma, `&` or a space and is not in quotes is still cut at it. **Behaviour
  change:** `EncryptionUtils.mask(value)` (and `mask()` in the test base classes) shows the first and last two characters only for a
  value of 16 or more characters; a shorter one is `***`. The Extent report's entry for an unexpected failure (an `Assert`, a
  timeout, an exception) is written from a masked copy of the exception, so `password=...` in a JDBC or HTTP error no longer
  appears in the HTML; an exception without secrets is reported unchanged.
- **Behaviour change: `EncryptionUtils`** throws when no key is configured, instead of returning `null`.
- `SecretDetector` checks a configuration map's keys by name as well as its values, so `db.password=hunter2`
  (a short value no pattern matches) is reported. Placeholders (`${DB_PASSWORD}`, `<...>`, `ENC(...)`, `***`),
  blanks and booleans are not findings.
- `ElementInspectionActions.verifyPartialAttribute` returns whether it matched (it returned nothing and
  logged). `getBackgroundColor` reads `background-color` (it read `color`).
- `TestEventCollector`: one event that cannot be written no longer ends the writer thread (every later event
  used to be dropped with a misleading "queue full" warning).
- **Behaviour change (Cucumber):** a scenario fails when the application URL cannot be opened. It used to log a
  warning and run against a blank page. A blank URL still means "nothing to open".

### Selenium

- **Full-page screenshots are stitched at the right place.** The browser cannot scroll past the bottom of the page, so the last
  strip is taken from higher up than asked; it was drawn at the asked position, which repeated a band of the page and cut off the
  real bottom (a 2500 px page in a 1000 px window lost its last 500 px). Each strip is now placed at the scroll position the page
  reports, and the image is scaled by `devicePixelRatio`, so a HiDPI screen is stitched at its own scale.
- **Behaviour change: `waitApiToLoad()` waits for API calls.** It returned as soon as the page had loaded any resource, so it never
  waited for a call. It now waits (up to 30 seconds) until no XHR, fetch or jQuery AJAX call is in flight, as counted by the page-side
  tracker that `waitForPageAndApiReady()` installs. A call that started before the tracker was installed on that page is not seen:
  call `waitForPageAndApiReady()` once after navigating, then the action, then `waitApiToLoad()`. A page with no sub-resources no
  longer waits out the whole 30 seconds.
- **Secrets no longer reach the report through typed text, clicks, captured URLs or the Grid URL.** `clearAndType`, `typeAndTab` and
  `typeAndEnter` write `***` for a field of `type="password"`, or whose id, name or autocomplete mentions a password, secret, token or
  CVV (or that cannot be read); other fields still show the text. Clicking a filled password box no longer reports its value. With
  `maskSecrets=true` the API capture masks `?access_token=...`-style values in the URL (cURL files and `collected_apis.txt`), and
  the Grid hub URL is logged and quoted in its error with `user:key@` credentials masked. `typeAlert` still reports what was typed.
- **A failed report step now says which page the browser was on.** Under every failed step the report adds one line:
  `Page at the failure: <URL> | title: <title>` (a credential in the URL is masked, a long one is cut). A failure like "the Leads
  link is missing" can then be read as "the browser was back on the login page" without opening the screenshot. An open alert is
  reported but not touched (reading the URL would dismiss it), a dead browser is reported as not readable, and the failure's own
  message is unchanged, because the retry engine compares it between attempts. New hook `Reporter.failureContext()`.
- **Behaviour change: window switching waits.** `switchToWindow(index)` waits (short wait time) for the window
  to open instead of failing at once with "index out of bounds". `switchToWindowByTitle` / `ByUrl` try each
  window, return whether one matched, and when none does put the browser back on the window it started on.
- **Two-locator lookups poll both locators together** with the implicit wait off, for one implicit period in
  total. They used to wait the whole implicit period on the primary before trying the fallback (up to twice
  that when both missed). New helper `ImplicitWait.without(driver, action)`; explicit waits no longer stack on
  top of the implicit one.
- **File upload on Selenium Grid.** The Grid session gets a `LocalFileDetector`, so `sendKeys(path)` uploads the
  file from the test machine to the node. When `sendKeys` is refused on a remote session the step now fails
  with the reason instead of driving a `Robot` on the test runner.
- The video recorder no longer takes a frame while an alert is open (a screenshot dismisses it under W3C, which
  made the test's own `acceptAlert()` fail).
- `BrowserFactory` quits a browser it launched if applying the timeouts then fails (it was left running).
- Pool health checks run on shared daemon threads (each used to leave a non-daemon thread behind when the
  driver hung).
- Pool: `maxReuseCount` is honoured (the counter restarted at 1 on every reuse); a second browser type is
  served in the same run; headless follows the suite parameter and the project setting, not only `-Dheadless`;
  the temporary screenshot file is deleted after it is copied.

### Build, CI and quality

- CI runs every module's tests. The two workflows that selected a TestNG group no test declared (`security.yml`,
  `performance.yml`) are removed.
- Quality gates fail the build: JaCoCo line-coverage floor per module, PMD priority 1 and 2, SpotBugs High.
- **Build now needs Maven 3.8.8+ and JDK 17+** (enforced), compiles with `--release 17` so a newer JDK cannot
  let a newer API into a Java 17 build, and every plugin version is pinned (enforced: an unpinned plugin fails
  the build).
- Dependency upgrades for known vulnerabilities, SnakeYAML override fixed, Dependabot added.
- `gitleaks` scans every push and pull request.

### Environment, layering and code hygiene

- **Behaviour change: a production run started with `env` is now treated as production by the browser safety policy.** The
  environment is chosen as `environment` or its alias `env`, and every workflow, suite XML and the Dockerfile use `env`, but the
  policy read only `environment`: with `-Denv=prod` (or an `env` suite parameter) it still saw "dev" and accepted invalid TLS
  certificates and switched off Chrome's download protection in production. One implementation now
  (`ConfigResolver.resolveEnvironment` / `isProduction`), used by the project configuration, the browser policy and the ZAP guard.
- **Behaviour change: a ZAP active scan is refused in production** unless `zap.allow.production.scan=true`; see the README.
- **Layering:** `design.patterns..` (browser factories and the driver pool) read the project configuration directly in three
  classes. `BrowserSecurityPolicy` and `RemoteGridBrowser` no longer do (the policy gets a parameter source from
  `DriverPoolManager`, the legacy `RemoteGridBrowser(String)` constructor reads `gridHubUrl` / `GRID_HUB_URL`, else the default
  hub), and a new ArchUnit rule fails the build if any class there other than the `DriverPoolManager` adapter depends on
  `com.framework.config.data` (`ConfigResolver`, a stateless utility, excepted).
- **PMD gate raised from priority 2 to 4.** The 49 findings of priority 3 and 4 are fixed: unused imports, fields and parameters
  (including five write-only fields in `RequestSpecBuilder`; its `setOauthBasePath` stored its argument in a field nothing read and
  is now a documented, deprecated no-op), redundant `public` on interface methods, empty catch blocks, a stray semicolon.

### Dependency and plugin updates

Taken from the open Dependabot pull requests, each batch built with the whole reactor and the three real-Chrome smoke
suites before the next. Some needed more than the version number:

- **Cucumber 7.21.1 to 8.0.4 needs a JSON library and brings none.** Dependabot's own branch failed because the runner's JSON
  report could not be written ("Cucumber needs a JSON library to write reports"). It only passed here by accident, through
  Jackson 3 arriving transitively from `logstash-logback-encoder` 9. `autoframex-cucumber` now declares
  `tools.jackson.core:jackson-databind` (3.2.3, the version Cucumber is built against) itself. Recreated both ways: without the
  declaration and with Logstash 8.1 the smoke suite fails with that message; with it, it passes. Report files are valid.
- **Surefire stays below 3.6.** From 3.6.0 Surefire runs TestNG on the JUnit Platform and rejects `suiteXmlFiles`, and every
  module runs from a suite XML. Pinned to 3.5.4 (from 3.0.0-M7); Dependabot is told to ignore 3.6 and later.
- **SpotBugs plugin stays at 4.10.3.0.** 4.10.4.0 and later need Maven 3.8.9; this build supports 3.8.8. Dependabot is told to ignore them.
- Updated: Selenium 4.33.0 to 4.51.0, REST Assured 5.5.0 to 6.3.0, Apache POI 5.4.1 to 6.0.0, Logback 1.5.18 to 1.6.5, Logstash
  encoder 8.1 to 9.0, Jackson 2.18.0 to 2.22.4, SnakeYAML 2.6 to 2.7, commons-io 2.19.0 to 2.22.0, WireMock 3.9.1 to 3.13.2;
  the Maven plugins (compiler 3.16.0, enforcer 3.6.3, JaCoCo 0.8.15, PMD 3.28.0, Checkstyle 3.6.0, clean/resources/jar/install/deploy/site);
  and the GitHub Actions (checkout 7, setup-java 6, upload-artifact 7, setup-chrome 2, gitleaks-action 3).
- Not verified: OWASP Dependency-Check 10.0.4 to 13.0.0 (it is not part of the build and needs the NVD feed; run
  `mvn dependency-check:check` once before relying on the weekly workflow).

### CI

- `sonar.yml` is skipped, with a notice and a job summary, when the `SONAR_TOKEN` and `SONAR_HOST_URL` secrets are not both
  set (previously it ran the whole build and then failed on every push, and on every fork's pull request, because the
  analysis step had no token). Add both secrets to enable the analysis.

### Security and secrets

- Log lines, exception messages and test events mask credentials (JSON, `key=value`, `Authorization` headers);
  the masking regex no longer takes quadratic time on long lines (20,000 characters: 16 s down to 4 ms).
- JMeter result files are untracked and ignored; credential defaults are blank. The credentials that were
  committed earlier are still in git history: they must be rotated (see README, *Secrets*).

### Cucumber

- **Behaviour change: the lifecycle hooks moved to `CucumberHooks`.** `CucumberProjectBase` defined the hooks
  itself, and Cucumber-JVM refuses to load a step class that extends a class with hooks, so the documented
  `class LoginSteps extends CucumberProjectBase` could not run at all. Step classes still extend
  `CucumberProjectBase`; add `com.framework.cucumber.api.base` to the runner's glue so Cucumber finds
  `CucumberHooks`. Without that entry no browser is acquired.
- The hooks now initialize the driver pool (a plain Cucumber run has no `@BeforeTest` to do it), and the pool
  accepts a null `Method` (a scenario has none): `setupDriver(null, ...)` used to throw
  `NullPointerException`. New `DriverPoolManager.isPoolInitialized()`.
- Scenarios tagged `@api` get no browser: both hooks carry the tag expression `not @api`. The example
  `ScenarioHooks` (video and failure evidence) now sits on top of `CucumberHooks` (order 200) instead of
  acquiring a second browser, the example step classes extend `CucumberProjectBase`, and its contexts extend
  `CucumberScenarioContext`.
- CI runs a Cucumber lifecycle smoke (`autoframex-cucumber/testng-smoke.xml`, `CucumberSmokeRunner`): one
  scenario with a real headless Chrome and a `data:` page, no network, with `-DfailIfNoTests=true` so a runner
  that selects no scenario fails instead of passing with zero tests. A runner must not extend another runner:
  Cucumber merges the options of superclasses.

### Security

- **`SecurityTestBase` could not run.** Any subclass made TestNG stop the whole suite with "The following methods
  have cyclic dependencies": `generateZapReport` declared `dependsOnMethods = "endReport"`, while TestNG already runs a
  subclass's `@AfterSuite` before its superclass's. No test in the repository extended the class, so nobody saw it.
  The explicit dependency is gone, and `SecurityTestBaseLifecycleTest` is the first subclass, run inside the real TestNG
  lifecycle against a fake ZAP.
- A security suite no longer pre-warms two real Chrome browsers it never uses (the inherited `@BeforeTest`).
- **Reporter:** a test class with neither `@TestMetadata` nor `setValues()` got a default name but a `null` author and
  category, and `startTestCase()` threw `NullPointerException` in `@BeforeClass`, skipping every method of the class.
  Author and category now default to `unknown` and `uncategorized`.
- ZAP calls carry an API key when `zap.api.key` or `ZAP_API_KEY` is set (header, not URL). The ZAP check at suite start
  uses the same timeouts and error handling as every other call. New `ZapSecurityUtils.verifyReachable`.
- **Behaviour change: `InputSanitizer`.** It had no test and was wrong both ways: ordinary text containing "select",
  "update", "create" or "script" was reported as SQL injection, while payloads like `<details open ontoggle=...>`,
  `' OR 'a'='a` or `data:text/html` passed. Detection is now statement-shaped, so a project that relied on a
  bare keyword being flagged will see fewer reports and more real ones. `sanitize` escapes CR, LF and the Unicode line
  separators.
- `SecretDetector`: the connection-string patterns took 12 s on 50,000 characters of `jdbc:jdbc:...` (every start
  position scanned to the end); lengths are now bounded. A repeated group in the new `InputSanitizer` pattern
  overflowed the stack on 30,000 columns; it is bounded too, and both have hostile-input tests.

### Performance

- **`PerformanceTestBase` could not measure a page.** It skips browser acquisition for API tests, and gave a page test no
  way to get one: `measurePageLoad` failed with "No WebDriver available. Ensure @BeforeMethod executed", which it never
  would. New `openBrowser(url)` (starts the pool on first use, returns the browser to it when the test ends);
  `measurePageLoad` and `getPageTimingMetrics` say to call it when there is no browser.
- **Behaviour change:** an API performance suite no longer pre-warms two real Chrome browsers it never uses (the inherited
  `@BeforeTest`), so it no longer needs Chrome installed. A page test that relied on that must call `openBrowser`.
- **Navigation Timing reported about -1.8 trillion while a page was still loading** (`0 - navigationStart`), against a
  Javadoc that promised 0, in `getPageLoadTimeMs`, `getFullTimingMetrics` (which the automatic page-load report line also
  uses) and `getDomContentLoadedMs` (which carried its own unguarded copy). A timing not reached yet is now 0, never
  negative. Checked in real Chrome (`PageTimingSupportBrowserTest`).
- A load test keeps up to five distinct failure reasons, so "100% failed" says why (`LoadTestResult.getFailureSamples()`).
- CI runs a performance browser smoke (`autoframex-performance/testng-smoke.xml`), with `-DfailIfNoTests=true`.

### Database

- **Parameterised statements.** `executeQuery(sql, params...)` and `executeUpdate(sql, params...)` (on `DatabaseConnection`
  and `DBManager`) bind values with prepared statements. The module took only raw SQL text, so a value with a quote in
  it (`O'Brien`) broke the statement and a value from outside could change it. A parameter count that does not match the
  placeholders fails.
- **A statement that never answers no longer hangs the test**: it is cancelled after `db.query.timeout.seconds`
  (default 60; `0` disables; a non-numeric value fails loudly). MySQL connections get a 10 s connect timeout (the
  driver's own default is none) unless the URL sets `connectTimeout`.
- **Behaviour change:** `connect(url, ...)` on a connection that is already open to a *different* URL throws instead of
  silently answering with the first connection (the caller would have run statements against the wrong database).
- Every query paid two extra `isValid` round trips (the staleness check ran in `DBManager.getConnection` and again inside
  the connection); the execute paths now check locally.
- A password in a JDBC URL (`?password=...`, `user:password@host`) is shown as `***` in logs and in the
  "Could not connect" message (`JdbcUrls.redact`).
- The JDBC layer is now tested against an in-memory H2 database (new test-scope dependency, 2.3.232); before, only
  `DBManager` was tested, with fake connections.

### TestNG base class (`ProjectSpecificMethods`) and the API module

- **`ApiTestBase` (new, `autoframex-api`).** An API-only project has no Selenium and so no `ProjectSpecificMethods`;
  it had to subclass the abstract `Reporter` itself, implement its screenshot method and remember to write the cleanup
  hook (nothing said so). `ApiTestBase` provides the report and runs `ApiCleanup` after every test
  (`ApiTestBaseLifecycleTest` is the first API test to run inside the lifecycle with only core and api on the classpath).
- **Video recording can be switched off:** `-Dvideo.enabled=false` (env `VIDEO_ENABLED`, suite parameter
  `video.enabled`). It is on by default, as before. Every UI test used to take a screenshot twice a second whether or not
  anything would be kept (only a failed test keeps its video).
- **The data provider names an oversubscribed pool.** `fetchData` is `parallel = true`, TestNG runs it on 10 threads, the
  pool holds 5 browsers and a thread waits only the borrow timeout (30 s) for one, so with long UI tests rows 6 to 10
  failed with "Cannot acquire driver" and nothing said why. The run now logs a warning with both numbers and the setting
  to change (`data-provider-thread-count`).

### API module

- Shared token cache, `ApiRequest`, typed responses, `ApiAssertions`, safe-call retries, cURL repro, cleanup
  registry, unique data, `ApiAwait`, `ApiConfig`, and an API-only Jenkins pipeline (`Jenkinsfile.api`). See
  `autoframex-api/README.md`.

### Documentation

- `CONTRIBUTING.md` moved to the repository root (it lived in the git-ignored `docs/` folder) and no longer
  links to documents that do not exist. New `CHANGELOG.md` and `RELEASING.md`. README brought up to date.
