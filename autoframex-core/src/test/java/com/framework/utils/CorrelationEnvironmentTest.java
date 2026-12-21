package com.framework.utils;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import com.framework.config.data.ConfigManager;
import com.framework.observability.CorrelationContext;

/**
 * The {@code environment} written into every test event. It was read once, at class load, from the {@code ENVIRONMENT}
 * variable alone, so a run started with {@code -Denv=qa} or a suite {@code <parameter name="environment" value="qa"/>}
 * (the usual ways, and what the run really used) still published {@code environment: "local"}, and a dashboard grouped by
 * environment put every run in one bucket.
 */
public class CorrelationEnvironmentTest {

	private static final class EventReporter extends Reporter {
		@Override
		public long takeSnap() {
			return 0;
		}
	}

	@SuppressWarnings("unused")
	public void someTestMethod() {
	}

	private String savedEnvironment;
	private String savedEnv;

	@BeforeMethod
	public void isolate() {
		savedEnvironment = System.clearProperty("environment");
		savedEnv = System.clearProperty("env");
		ConfigManager.bindContext("correlation-environment-" + System.nanoTime());
	}

	@AfterMethod(alwaysRun = true)
	public void restore() {
		ConfigManager.getInstance().reset();
		ConfigManager.bindContext(null);
		CorrelationContext.clear();
		restoreProperty("environment", savedEnvironment);
		restoreProperty("env", savedEnv);
	}

	private static void restoreProperty(String key, String value) {
		if (value == null) {
			System.clearProperty(key);
		} else {
			System.setProperty(key, value);
		}
	}

	private static void requireNoEnvironmentVariable() {
		String variable = System.getenv("ENVIRONMENT");
		if (variable != null && !variable.isBlank()) {
			throw new SkipException("ENVIRONMENT is set in this process; the default-name case cannot run here");
		}
	}

	private static ConcurrentMap<String, String> params(String... keyValues) {
		ConcurrentMap<String, String> map = new ConcurrentHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put(keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	@Test
	public void theConfigurationKnowsTheEnvironmentOfTheRun() {
		requireNoEnvironmentVariable();
		ConfigManager.getInstance().initializeConfig(params("env", "qa"));

		Assert.assertEquals(ConfigManager.getInstance().getEnvironment(), "qa", "the 'env' alias counts");
	}

	@Test
	public void aSystemPropertyCountsToo() {
		requireNoEnvironmentVariable();
		System.setProperty("env", "qa");

		Assert.assertEquals(ConfigManager.getInstance().getEnvironment(), "qa");
	}

	@Test
	public void aContextStartedWithAnEnvironmentCarriesIt() {
		CorrelationContext.init("qa");

		Assert.assertEquals(CorrelationContext.get().getEnvironmentId(), "qa");
	}

	@Test
	public void withNothingSetTheEventSaysDevBecauseThatIsWhereTheRunWent() {
		requireNoEnvironmentVariable();

		CorrelationContext.init();

		Assert.assertEquals(CorrelationContext.get().getEnvironmentId(), "dev");
	}

	@Test
	public void theReporterStartsEachTestWithTheEnvironmentOfTheRun() throws Exception {
		requireNoEnvironmentVariable();
		ConfigManager.getInstance().initializeConfig(params("environment", "qa"));
		Reporter reporter = new EventReporter();
		ExtentReportManager.initReportInfrastructure("CorrelationEnvironmentTest");
		reporter.startTestCase();
		Method method = CorrelationEnvironmentTest.class.getDeclaredMethod("someTestMethod");

		reporter.setNode(method, null);

		Assert.assertEquals(CorrelationContext.get().getEnvironmentId(), "qa");
	}
}
