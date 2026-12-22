package com.framework.utils;

import java.io.File;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;

import org.testng.ITestContext;
import org.testng.ITestResult;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.AfterSuite;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.BeforeSuite;
import org.testng.annotations.BeforeTest;

import com.aventstack.extentreports.ExtentReports;
import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.MediaEntityBuilder;
import com.aventstack.extentreports.Status;
import com.aventstack.extentreports.model.Media;
import com.framework.config.data.ConfigManager;

import com.framework.observability.CorrelationContext;
import com.framework.observability.RetryCount;
import com.framework.observability.FailureCategorizer;
import com.framework.observability.FlakyTestTracker;
import com.framework.observability.ResourceUsageAccumulator;
import com.framework.observability.TestEvent;
import com.framework.observability.TestEventCollector;

/**
 * Abstract base class for test reporting and framework initialization.
 *
 * KEY FIXES:
 * 1. @BeforeSuite does NOT accept ITestContext - removed parameter injection.
 * 2. @BeforeTest is used as a bridge to extract suite/test parameters from
 * ITestContext (which IS supported there) and pass them to ConfigManager
 * before @BeforeClass runs.
 * 3. Null guards added on 'extent' to prevent NPE if @BeforeSuite fails.
 *
 * <p>Deliberately has no compile-time dependency on the WebDriver pool
 * (design.patterns.object.pool) — this class lives in the framework's core
 * module and must stay usable by non-UI (API-only) consumers (TD-20's
 * multi-module split). {@code SeleniumBase} (which extends this class, in the
 * selenium module) has its own @BeforeTest/@AfterSuite hooks for pool
 * bind/init/shutdown — see that class.
 *
 * Correct TestNG Execution Order:
 *
 * @BeforeSuite -> initSuite() (no params - sets up report folder only)
 * @BeforeTest -> initFromContext() (ITestContext OK here - inits config)
 * @BeforeClass -> startTestCase() (creates extent test node)
 * @BeforeMethod -> setNode() (creates method node)
 * @Test -> test runs
 * @AfterMethod -> tearDownTest()
 * @AfterSuite -> endReport()
 */
public abstract class Reporter implements StepReporter {

    private static final Logger logger = LoggerFactory.getLogger(Reporter.class);

    // ExtentTest node tracking (per-thread) — the ExtentReports instance itself
    // and the report folder/file naming live in ExtentReportManager (TD-07).
    // The class's parent node is per test-class INSTANCE, not per thread: it was a ThreadLocal set
    // on the @BeforeClass thread, so under parallel methods a worker thread either found no parent
    // (and invented a bare one) or kept the previous class's parent and filed its methods there.
    private volatile ExtentTest classNode;

    // File name (inside the report's images/ folder) of the screenshot taken for this thread's failed
    // test; set by the selenium module in its @AfterMethod, consumed by tearDownTest.
    private static final ThreadLocal<String> failureEvidenceFile = new ThreadLocal<>();
    private static final ThreadLocal<ExtentTest> test = new ThreadLocal<>();

    // Test metadata (set by child class in @BeforeClass)
    protected String testcaseName;
    protected String testDescription;
    protected String authors;
    protected String category;
    protected String excelFileName;

    // Observability — per-test start time (ThreadLocal, matches pattern of other TLs)
    private static final ThreadLocal<Long> testStartTimeMs = new ThreadLocal<>();

    // =========================================================================
    // STEP 1 — @BeforeSuite: NO parameters allowed here by TestNG
    // Only set up the report folder and ExtentReports object.
    // =========================================================================

    /**
     * Initializes logging/event infrastructure ONLY.
     *
     * CRITICAL: TestNG does NOT support ITestContext injection in @BeforeSuite.
     * Attempting to inject it causes:
     * "Native Injection is NOT supported for @BeforeSuite annotated startReport"
     *
     * The suite name is required to name the report file, so the report
     * folder/file itself is created in @BeforeTest (see {@link #initFromContext}),
     * where ITestContext IS supported.
     */
    @BeforeSuite(alwaysRun = true)
    public synchronized void startReport() {
        // Route any remaining java.util.logging calls (Selenium internals, etc.) through Logback
        SLF4JBridgeHandler.removeHandlersForRootLogger();
        SLF4JBridgeHandler.install();

        TestEventCollector.init("logs");

        logger.info("========================================");
        logger.info("=== @BeforeSuite: Initializing Report ===");
        logger.info("========================================");
        logger.info("=== @BeforeSuite Complete ===");
    }

    // =========================================================================
    // STEP 2 — @BeforeTest: ITestContext IS supported here.
    // Initialize config and driver pool with suite parameters.
    // =========================================================================

    /**
     * Initializes configuration and WebDriver pool using TestNG parameters.
     *
     * ITestContext is fully supported in @BeforeTest and gives access to:
     * - Suite-level parameters from testng.xml
     * - Test-level parameters from testng.xml
     *
     * This runs AFTER @BeforeSuite and BEFORE @BeforeClass, making it the
     * correct place to set up the pool that @BeforeClass depends on.
     *
     * @param context TestNG test context (auto-injected - supported here)
     */
    @BeforeTest(alwaysRun = true)
    public synchronized void initFromContext(ITestContext context) {
        logger.info("=== @BeforeTest: Initializing Pool & Config ===");

        String suiteName = (context != null && context.getSuite() != null)
                ? context.getSuite().getName() : null;
        ExtentReportManager.initReportInfrastructure(suiteName);

        // Extract parameters from TestNG XML
        ConcurrentMap<String, String> suiteParams = extractSuiteParameters(context);
        logger.info("Suite parameters extracted: " + suiteParams);

        // Bind this (suite-initiating) thread to its config context before
        // touching the singleton-turned-registry. @BeforeMethod re-binds again
        // per test method, since parallel="methods"/"classes" run methods on
        // different worker threads than the one that ran this @BeforeTest.
        //
        // NOTE: the WebDriver pool (design.patterns.object.pool.DriverPoolManager)
        // is deliberately NOT touched here — Reporter lives in the framework's
        // core module and must not have a compile-time dependency on the selenium
        // module (TD-20's multi-module split). Pool bind/init happens in
        // SeleniumBase's own @BeforeTest hook instead (selenium module), which
        // runs after this one since SeleniumBase extends Reporter.
        String contextId = ConfigManager.resolveContextId(suiteParams);
        ConfigManager.bindContext(contextId);

        // Initialize configuration (safe to call multiple times - idempotent)
        ConfigManager.getInstance().initializeConfig(suiteParams);
        logger.info("✓ Configuration initialized: "
                + ConfigManager.getInstance().getConfigSummary());

        logger.info("=== @BeforeTest Complete ===");
    }

    // =========================================================================
    // STEP 3 — @BeforeClass: extent is guaranteed non-null here.
    // Create the test case node for reporting.
    // =========================================================================

    /**
     * Creates a test case node in ExtentReports.
     * Runs once per test class, AFTER @BeforeTest.
     *
     * Null guard on 'extent' prevents NPE if report setup failed.
     */
    @BeforeClass(alwaysRun = true)
    public void startTestCase() {
        // Guard: if extent failed to initialize, log and skip
        ExtentReports extent = ExtentReportManager.getExtent();
        if (extent == null) {
            logger.error("ExtentReports not initialized - @BeforeSuite may have failed.");
            return;
        }

        // @TestMetadata annotation takes precedence over legacy setValues() fields
        TestMetadata meta = this.getClass().getAnnotation(TestMetadata.class);
        if (meta != null) {
            testcaseName   = meta.name();
            testDescription = meta.description();
            authors        = meta.authors();
            category       = meta.category();
            if (!meta.excelFile().isEmpty()) {
                excelFileName = meta.excelFile();
            }
            logger.info("TestMetadata annotation found on " + this.getClass().getSimpleName());
        }

        // Final fallback: if neither annotation nor setValues() provided a name
        if (testcaseName == null || testcaseName.isEmpty()) {
            testcaseName = this.getClass().getSimpleName();
            logger.warn("testcaseName not set, defaulting to: " + testcaseName);
        }
        // ExtentReports rejects null here (NullPointerException from assignAuthor/assignCategory), which used to
        // skip every method of a class that had no @TestMetadata annotation.
        if (testDescription == null) {
            testDescription = "";
        }
        if (authors == null || authors.isBlank()) {
            authors = "unknown";
        }
        if (category == null || category.isBlank()) {
            category = "uncategorized";
        }

        logger.info("Creating test case node: " + testcaseName);

        synchronized (extent) {
            ExtentTest parent = extent
                    .createTest(testcaseName, testDescription)
                    .assignAuthor(authors)
                    .assignCategory(category);

            classNode = parent;
        }

        logger.info("✓ Test case node created: " + testcaseName);
    }

    // =========================================================================
    // STEP 4 — @BeforeMethod: ITestContext IS supported here too.
    // Create the test method node for reporting.
    // =========================================================================

    /**
     * Creates a test method node in ExtentReports.
     * Runs once per test method.
     *
     * @param method  test method being executed (auto-injected)
     * @param context TestNG context (auto-injected - supported in @BeforeMethod)
     */
    @BeforeMethod(alwaysRun = true)
    public void setNode(Method method, ITestContext context) {
        // Guard: if extent failed to initialize, skip node creation
        ExtentReports extent = ExtentReportManager.getExtent();
        if (extent == null) {
            logger.error("ExtentReports not initialized - skipping node creation.");
            return;
        }

        String methodName = method.getName();
        logger.info("Creating test method node: " + methodName);

        ExtentTest parent = classNode;

        // Fallback: if parent node missing, create a default one (once per class instance)
        if (parent == null) {
            synchronized (extent) {
                parent = classNode;
                if (parent == null) {
                    logger.warn("Parent node not found for " + methodName + ", creating default.");
                    String name = (testcaseName != null) ? testcaseName
                            : this.getClass().getSimpleName();
                    parent = extent.createTest(name);
                    classNode = parent;
                }
            }
        }

        ExtentTest child = parent.createNode(methodName);
        test.set(child);

        CorrelationContext.init(ConfigManager.getInstance().getEnvironment());
        testStartTimeMs.set(System.currentTimeMillis());

        logger.debug("✓ Method node created: " + methodName);
    }

    // =========================================================================
    // REPORTING
    // =========================================================================

    /**
     * Static twin of {@link #reportStep(String, String, boolean)} for callers with
     * no {@code Reporter}/{@code SeleniumBase} instance — namely
     * {@code com.api.rest.assured.base.RestAssuredListener} (autoframex-api),
     * which times every API call as a REST Assured {@code Filter} and needs to
     * write the result into this thread's current ExtentTest node. Reads the
     * same {@code static final ThreadLocal<ExtentTest> test} field every
     * instance method already uses, so it lands in the same report node a
     * concurrently-running UI action's steps do.
     *
     * <p>Screenshots never apply to an API call, so this intentionally has no
     * {@code bSnap} parameter — always {@code false}. Unlike
     * {@link #reportStep(String, String, boolean)}, a {@code "FAIL"} status here
     * does <b>not</b> throw {@code TestStepFailedException} — this runs inside
     * REST Assured's filter chain mid-HTTP-call, where throwing would corrupt
     * request handling rather than fail the test cleanly. Automatic API timing
     * is pure observability (see the framework-3.1 performance-capture design):
     * every call is logged at {@code INFO} (2xx/3xx) or {@code WARNING} (4xx/5xx),
     * never {@code FAIL} — {@code "FAIL"} is only handled here for completeness
     * if a future caller needs it.
     *
     * @param desc   step description (e.g. {@code "API GET /incident — 214ms (status 200)"})
     * @param status PASS | FAIL | WARNING | SKIPPED | INFO
     */
    public static void reportApiStep(String desc, String status) {
        ExtentTest currentTest = test.get();
        if (currentTest == null) {
            logger.debug("No test node - cannot report API step: " + desc);
            return;
        }
        synchronized (currentTest) {
            switch (status.toUpperCase()) {
                case "PASS":
                    currentTest.pass(desc);
                    break;
                case "FAIL":
                    currentTest.fail(desc);
                    break;
                case "WARNING":
                    currentTest.warning(desc);
                    break;
                case "SKIPPED":
                    currentTest.skip("Skipped: " + desc);
                    break;
                case "INFO":
                default:
                    currentTest.info(desc);
                    break;
            }
        }
    }

    /**
     * Captures the calling thread's current ExtentTest node so it can be bound
     * onto a different (typically pool-worker) thread via {@link #runWithNode}.
     *
     * <p>Needed because {@code test} is a plain {@code ThreadLocal} — a new
     * thread (e.g. one from an {@code ExecutorService}) never inherits it, so
     * {@link #reportApiStep} silently no-ops for API calls made from inside a
     * worker pool. Found live: {@code ApiPerformanceUtils.runLoadTest()}'s
     * concurrent workers dropped every one of their calls' timing until this
     * was wired in.
     *
     * @return the current node, or {@code null} if none is bound on this thread
     */
    public static ExtentTest captureCurrentNode() {
        return test.get();
    }

    /**
     * Runs {@code task} with {@code node} bound as this thread's current
     * ExtentTest node for the duration of the call — see {@link #captureCurrentNode}.
     * Always clears the binding afterward, since thread-pool threads are reused
     * for unrelated work afterward and must not leak a stale node into it.
     *
     * @param node the node captured on another thread via {@link #captureCurrentNode}
     *             (may be {@code null} — then this is a plain passthrough)
     * @param task the work to run with that node bound
     */
    public static void runWithNode(ExtentTest node, Runnable task) {
        if (node == null) {
            task.run();
            return;
        }
        test.set(node);
        try {
            task.run();
        } finally {
            test.remove();
        }
    }

    /**
     * Reports a test step with status and optional screenshot.
     *
     * @param desc   step description
     * @param status PASS | FAIL | WARNING | SKIPPED | INFO
     * @param bSnap  whether to capture a screenshot
     */
    public void reportStep(String desc, String status, boolean bSnap) {
        ExtentTest currentTest = test.get();

        if (currentTest == null) {
            logger.warn("No test node - cannot report: " + desc);
            // A failed step must still fail the test. Without a node (a worker thread that never
            // bound one, or a step after teardown) there is nowhere to write it, but returning
            // here used to turn the failure into a log line and let the test pass.
            if ("FAIL".equalsIgnoreCase(status)) {
                throw new com.framework.exception.TestStepFailedException("Test failed: " + desc);
            }
            return;
        }

        // ExtentReports 5.x: MediaEntityBuilder.createScreenCaptureFromPath().build()
        // returns Media directly (not a provider wrapper). The v3 getMedia()==null bug
        // no longer exists; null-safety is sufficient.
        Media img = null;

        if (bSnap && !status.equalsIgnoreCase("INFO")
                && !status.equalsIgnoreCase("SKIPPED")) {
            long snapNumber = takeSnap();
            try {
                String imagePathStr = "./" + ExtentReportManager.getFolderName() + "/images/" + snapNumber + ".jpg";
                File imageFile = new File(imagePathStr);

                if (imageFile.exists() && imageFile.length() > 0) {
                    // Relative path: HTML report and images/ folder share the same parent.
                    String reportPath = "./images/" + snapNumber + ".jpg";
                    img = MediaEntityBuilder.createScreenCaptureFromPath(reportPath).build();
                } else {
                    logger.warn("Screenshot not found at " + imageFile.getAbsolutePath()
                            + " — screenshot attachment skipped.");
                }
            } catch (Exception e) {
                logger.warn("Screenshot entity creation failed: " + e.getMessage());
            }
        }

        synchronized (currentTest) {
            switch (status.toUpperCase()) {
                case "PASS":
                    currentTest.pass(desc, img);
                    break;
                case "FAIL":
                    currentTest.fail(desc, img);
                    String context = failureContextOrNull();
                    if (context != null) {
                        currentTest.info(context);
                    }
                    throw new com.framework.exception.TestStepFailedException("Test failed: " + desc);
                case "WARNING":
                    currentTest.warning(desc, img);
                    break;
                case "SKIPPED":
                    currentTest.skip("Skipped: " + desc);
                    break;
                case "INFO":
                default:
                    currentTest.info(desc);
                    break;
            }
        }
    }

    /**
     * Extra words to write under a failed step, or {@code null} for none. The Selenium layer overrides it to say which page
     * the browser was on (URL and title), so a failure such as "the Leads link is missing" can be read, at once, as "the
     * browser was back on the login page", without opening the screenshot. It is a separate line, never part of the
     * failure's message, which the retry engine compares between attempts.
     */
    protected String failureContext() {
        return null;
    }

    private String failureContextOrNull() {
        try {
            return failureContext();
        } catch (RuntimeException e) {
            logger.debug("Could not describe the failure context: {}", e.toString());
            return null;   // never let a helper hide the failure it is describing
        }
    }

    /** Reports a step with screenshot enabled by default. */
    public void reportStep(String desc, String status) {
        reportStep(desc, status, true);
    }

    // =========================================================================
    // TEARDOWN
    // =========================================================================

    /**
     * Cleans up the thread-local test node after each method.
     *
     * @param method test method that completed
     * @param result test result
     */
    @AfterMethod(alwaysRun = true)
    public void tearDownTest(Method method, ITestResult result) {
        recordUnexpectedFailure(result);

        // --- Observability: build and publish test event ---
        try {
            long startMs = testStartTimeMs.get() != null ? testStartTimeMs.get() : System.currentTimeMillis();
            long endMs   = System.currentTimeMillis();
            String testName = method.getDeclaringClass().getSimpleName() + "#" + method.getName();
            boolean passed  = result.isSuccess();
            int     status  = result.getStatus();

            FlakyTestTracker.getInstance().record(testName, passed);

            CorrelationContext.Context ctx = CorrelationContext.get();
            TestEvent event = TestEvent.builder()
                .testId(testName)
                .suite(result.getTestContext().getSuite().getName())
                .feature(testcaseName != null ? testcaseName : "")
                .severity("")
                .owner(authors != null ? authors : "")
                .environment(ctx.getEnvironmentId())
                .browser(ConfigManager.getInstance().getConfig().getBrowserName())
                .startTimeMs(startMs)
                .endTimeMs(endMs)
                .durationMs(endMs - startMs)
                .status(passed ? "PASS" : status == ITestResult.SKIP ? "SKIP" : "FAIL")
                .failureCategory(FailureCategorizer.categorize(result.getThrowable()))
                .failureMessage(result.getThrowable() != null ? result.getThrowable().getMessage() : null)
                .retryCount(RetryCount.of(result))
                .flakyScore(FlakyTestTracker.getInstance().getFlakyScore(testName))
                .traceId(ctx.getTraceId())
                .buildId(ctx.getBuildId())
                .gitCommit(ctx.getCommitId())
                .containerId(ctx.getContainerId())
                .executionId(ctx.getExecutionId())
                .sessionId(ctx.getSessionId())
                .threadId(ctx.getThreadId())
                .resourceUsage(ResourceUsageAccumulator.drain())
                .build();

            TestEventCollector.publish(event);
        } catch (Exception e) {
            logger.warn("Failed to publish test event for {}: {}", method.getName(), e.getMessage());
        } finally {
            CorrelationContext.clear();
            testStartTimeMs.remove();
        }

        test.remove();
        logger.debug("Method completed: " + method.getName());
    }

    /**
     * Tells {@link #tearDownTest} which screenshot (a file in the report's {@code images/} folder)
     * belongs to the failure of the test that just ended on this thread.
     */
    protected static void noteFailureEvidence(String screenshotFileName) {
        failureEvidenceFile.set(screenshotFileName);
    }

    /**
     * Writes a failure that never went through {@link #reportStep} into the report. A test that ended
     * with a plain {@code Assert} failure, a {@code TimeoutException} or a {@code NullPointerException}
     * left its Extent node green (only the earlier PASS / INFO steps) while TestNG marked it failed, with
     * no stack trace and no screenshot. A {@code TestStepFailedException} is skipped: {@code reportStep}
     * already wrote its FAIL entry, with its own screenshot.
     */
    private void recordUnexpectedFailure(ITestResult result) {
        String evidenceFile = failureEvidenceFile.get();
        failureEvidenceFile.remove();
        try {
            Throwable raw = result.getThrowable();
            ExtentTest node = test.get();
            if (result.getStatus() != ITestResult.FAILURE || raw == null || node == null
                    || raw instanceof com.framework.exception.TestStepFailedException) {
                return;
            }
            Throwable thrown = MaskedThrowable.of(raw);   // a message such as "password=..." must not reach the HTML
            Media media = null;
            if (evidenceFile != null) {
                try {
                    media = MediaEntityBuilder.createScreenCaptureFromPath("./images/" + evidenceFile).build();
                } catch (Exception e) {
                    logger.warn("Failure screenshot could not be attached: {}", e.getMessage());
                }
            }
            synchronized (node) {
                if (media != null) {
                    node.fail(thrown, media);
                } else {
                    node.fail(thrown);
                }
            }
        } catch (RuntimeException e) {
            logger.warn("Could not record the failure in the report: {}", e.getMessage());
        }
    }

    /**
     * Flushes the report and shuts down the driver pool.
     * Runs once after all tests complete.
     */
    @AfterSuite(alwaysRun = true)
    public synchronized void endReport() {
        logger.info("=== @AfterSuite: Finalizing ===");

        TestEventCollector.flush();
        logger.info("Flaky test summary: {}", FlakyTestTracker.getInstance().getSummary());

        ExtentReports extent = ExtentReportManager.getExtent();
        if (extent != null) {
            synchronized (extent) {
                FlakyTestTracker.getInstance().getSummary().forEach((name, score) ->
                    extent.setSystemInfo("Flaky: " + name,
                            String.format("%.0f%% failure rate", score * 100)));
                extent.flush();
            }
            logger.info("✓ Report flushed: " + ExtentReportManager.getReportFolder() + "/"
                    + ExtentReportManager.getReportFileName());
        }

        FlakyTestTracker.getInstance().reset();

        // WebDriver pool shutdown deliberately NOT done here — see the note in
        // initFromContext(). SeleniumBase's own @AfterSuite hook handles it
        // (selenium module); TestNG runs @AfterSuite in reverse-hierarchy order,
        // so SeleniumBase's runs before this one.

        cleanupThreadLocals();
        logger.info("=== @AfterSuite Complete ===");
    }

    // =========================================================================
    // PRIVATE HELPERS
    // =========================================================================

    /**
     * Extracts all parameters from TestNG suite/test context.
     * Safe to call from @BeforeTest or @BeforeMethod, both of which support
     * ITestContext injection — subclasses reuse this to re-resolve the same
     * config/pool context id on worker threads (see {@link ConfigManager#resolveContextId}).
     *
     * @param context TestNG context
     * @return thread-safe map of parameters
     */
    protected ConcurrentMap<String, String> extractSuiteParameters(ITestContext context) {
        ConcurrentMap<String, String> params = new ConcurrentHashMap<>();

        if (context == null) {
            logger.warn("ITestContext is null, using defaults.");
            return params;
        }

        // Suite-level parameters
        if (context.getSuite() != null
                && context.getSuite().getXmlSuite() != null) {
            context.getSuite().getXmlSuite().getAllParameters()
                    .forEach(params::put);
        }

        // Test-level parameters (override suite params)
        if (context.getCurrentXmlTest() != null) {
            context.getCurrentXmlTest().getAllParameters()
                    .forEach(params::put);
        }

        params.put("suiteName", context.getSuite().getName());
        params.put("testName", context.getName());

        return params;
    }

    // =========================================================================
    // ABSTRACT & UTILITY
    // =========================================================================

    /** Takes a screenshot. Implemented by SeleniumBase. */
    public abstract long takeSnap();

    public String getTestName() {
        return testcaseName;
    }

    public Status getTestStatus() {
        ExtentTest parent = classNode;
        return parent != null ? parent.getModel().getStatus() : Status.SKIP;
    }

    public String getReportFolder() {
        return ExtentReportManager.getReportFolder();
    }

    /** Suite-name-based HTML report file name (e.g. {@code MySuite.html}), resolved by {@link ExtentReportManager#initReportInfrastructure}. */
    public static String getReportFileName() {
        return ExtentReportManager.getReportFileName();
    }

    public boolean isReportingInitialized() {
        return ExtentReportManager.getExtent() != null;
    }

    protected void cleanupThreadLocals() {
        test.remove();
        failureEvidenceFile.remove();
        testStartTimeMs.remove();
        ResourceUsageAccumulator.clear();
    }
}

