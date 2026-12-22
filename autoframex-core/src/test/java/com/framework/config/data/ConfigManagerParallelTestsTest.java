package com.framework.config.data;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * Two {@code <test>} blocks of one suite run side by side ({@code parallel="tests"}), both with the same
 * {@code configClass} and different settings (a Chrome one and a Firefox one is the usual case). They shared one
 * configuration, and each {@code @BeforeTest} rebuilt it for both: whichever test started last decided the browser, the
 * URL and the rest for the other, with only a log line to say so. Each distinct set of settings now gets its own context.
 */
public class ConfigManagerParallelTestsTest {

	private static ConcurrentMap<String, String> settings(String configClass, String testName, String... keyValues) {
		ConcurrentMap<String, String> map = new ConcurrentHashMap<>();
		map.put("configClass", configClass);
		map.put("suiteName", "Suite");
		map.put("testName", testName);
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put(keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	@Test
	public void testsWithDifferentSettingsGetDifferentContexts() {
		String base = "iso.DifferentSettings";

		String chrome = ConfigManager.resolveContextId(settings(base, "Chrome test", "browser", "chrome"));
		String firefox = ConfigManager.resolveContextId(settings(base, "Firefox test", "browser", "firefox"));

		Assert.assertNotEquals(chrome, firefox, "the two tests would have shared (and fought over) one configuration");
		Assert.assertEquals(chrome, base, "the first keeps the plain id, so nothing changes for a suite with one set of settings");
		Assert.assertTrue(firefox.startsWith(base), firefox);
	}

	@Test
	public void theSameSettingsAlwaysResolveToTheSameContext() {
		String base = "iso.SameSettings";
		String first = ConfigManager.resolveContextId(settings(base, "first", "browser", "chrome"));
		ConfigManager.resolveContextId(settings(base, "other", "browser", "firefox"));

		// Every hook of a test (@BeforeTest, @BeforeMethod, the data provider) resolves it again, on another thread.
		String again = ConfigManager.resolveContextId(settings(base, "first", "browser", "chrome"));
		String secondAgain = ConfigManager.resolveContextId(settings(base, "other", "browser", "firefox"));

		Assert.assertEquals(again, first);
		Assert.assertEquals(ConfigManager.resolveContextId(settings(base, "other", "browser", "firefox")), secondAgain);
		Assert.assertNotEquals(again, secondAgain);
	}

	@Test
	public void theNameOfTheTestIsNotASetting() {
		String base = "iso.NameIsNotASetting";

		String one = ConfigManager.resolveContextId(settings(base, "Login on Chrome", "browser", "chrome"));
		String two = ConfigManager.resolveContextId(settings(base, "Checkout on Chrome", "browser", "chrome"));

		Assert.assertEquals(one, two, "same settings: the tests share a configuration, as before");
	}

	@Test
	public void anExplicitContextIdIsUsedAsGiven() {
		Map<String, String> a = new HashMap<>(settings("iso.Explicit", "A", "browser", "chrome"));
		a.put("contextId", "mine");
		Map<String, String> b = new HashMap<>(settings("iso.Explicit", "B", "browser", "firefox"));
		b.put("contextId", "mine");

		Assert.assertEquals(ConfigManager.resolveContextId(a), "mine");
		Assert.assertEquals(ConfigManager.resolveContextId(b), "mine", "the user asked for these tests to share one context");
	}

	@Test
	public void noSettingsAtAllResolveToTheBase() {
		Assert.assertEquals(ConfigManager.resolveContextId(null), "default");
		Assert.assertEquals(ConfigManager.resolveContextId(new HashMap<>()), "default");
	}

	@Test
	public void twoTestsRunningTogetherEachSeeTheirOwnSettings() throws Exception {
		// A real configuration class: initializeConfig builds the configuration from it.
		String base = AutoFrameXConfiguration.class.getName();
		ConcurrentMap<String, String> chromeSettings = settings(base, "Chrome test", "browser", "chrome");
		ConcurrentMap<String, String> firefoxSettings = settings(base, "Firefox test", "browser", "firefox");
		CountDownLatch bothStarted = new CountDownLatch(2);
		CountDownLatch bothInitialised = new CountDownLatch(2);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			// What Reporter.initFromContext does for each <test>, then what a test method reads later on its own thread.
			Future<String> chrome = pool.submit(() -> runTest(chromeSettings, bothStarted, bothInitialised));
			Future<String> firefox = pool.submit(() -> runTest(firefoxSettings, bothStarted, bothInitialised));

			Assert.assertEquals(chrome.get(30, TimeUnit.SECONDS), "chrome");
			Assert.assertEquals(firefox.get(30, TimeUnit.SECONDS), "firefox");
		} finally {
			pool.shutdownNow();
		}
	}

	private static String runTest(ConcurrentMap<String, String> settings, CountDownLatch bothStarted,
			CountDownLatch bothInitialised) throws InterruptedException {
		bothStarted.countDown();
		bothStarted.await(10, TimeUnit.SECONDS);
		ConfigManager.bindContext(ConfigManager.resolveContextId(settings));
		ConfigManager.getInstance().initializeConfig(settings);
		bothInitialised.countDown();
		bothInitialised.await(10, TimeUnit.SECONDS);

		// A test method runs after both @BeforeTest hooks: it re-binds from its own test's settings and reads the config.
		ConfigManager.bindContext(ConfigManager.resolveContextId(settings));
		return ConfigManager.getInstance().getConfig().getBrowserName();
	}
}
