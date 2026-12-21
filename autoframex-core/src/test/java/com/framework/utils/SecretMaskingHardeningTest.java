package com.framework.utils;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import org.testng.Assert;
import org.testng.ITestNGMethod;
import org.testng.ITestResult;
import org.testng.annotations.Test;

import com.aventstack.extentreports.ExtentReports;
import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.reporter.ExtentSparkReporter;

/**
 * Secrets that used to reach logs and the Extent report: values in single quotes (SQL, Python-style maps), URL
 * credentials, cookie and session names, short secrets that {@code mask()} half-showed, and the exception text that
 * {@code recordUnexpectedFailure} wrote into the report as it was.
 */
public class SecretMaskingHardeningTest {

	// ------------------------------------------------------------------ maskSensitiveValues

	@Test
	public void aSingleQuotedValueIsMasked() {
		Assert.assertEquals(EncryptionUtils.maskSensitiveValues("password='hunter2'"), "password='***'");
		Assert.assertEquals(EncryptionUtils.maskSensitiveValues("{'password': 'hunter2', 'user': 'bob'}"),
				"{'password': '***', 'user': 'bob'}");
	}

	@Test
	public void aSingleQuotedValueInSqlIsMasked() {
		String masked = EncryptionUtils.maskSensitiveValues("SELECT id FROM users WHERE password = 'abc 123' AND active = 1");

		Assert.assertFalse(masked.contains("abc 123"), masked);
		Assert.assertTrue(masked.endsWith("AND active = 1"), "text after the closing quote is kept: " + masked);
	}

	@Test
	public void credentialsInsideAUrlAreMasked() {
		Assert.assertEquals(EncryptionUtils.maskSensitiveValues("https://admin:s3cr3t@hub.example.com/wd/hub"),
				"https://admin:***@hub.example.com/wd/hub");
		Assert.assertEquals(EncryptionUtils.maskSensitiveValues("connect to http://example.com:8080/path now"),
				"connect to http://example.com:8080/path now");
	}

	@Test
	public void sessionAndCookieNamesAreMasked() {
		Assert.assertFalse(EncryptionUtils.maskSensitiveValues("Set-Cookie: JSESSIONID=ABC123; Path=/").contains("ABC123"));
		Assert.assertFalse(EncryptionUtils.maskSensitiveValues("jsessionid=ABC123").contains("ABC123"));
		Assert.assertFalse(EncryptionUtils.maskSensitiveValues("passphrase=correct-horse").contains("correct-horse"));
		Assert.assertFalse(EncryptionUtils.maskSensitiveValues("credentials: abc123xyz").contains("abc123xyz"));
	}

	@Test
	public void ordinaryTextIsLeftAlone() {
		String text = "tests pass=3 fail=1 for cookie banner on https://example.com/login";

		Assert.assertEquals(EncryptionUtils.maskSensitiveValues(text), text);
	}

	// ------------------------------------------------------------------ mask()

	@Test
	public void aShortSecretIsNotHalfShown() {
		Assert.assertEquals(EncryptionUtils.mask("hunter2"), "***");
		Assert.assertEquals(EncryptionUtils.mask("S3cret!Pass1"), "***", "12 characters: 4 would be a third of it");
	}

	@Test
	public void aLongSecretShowsOnlyItsEnds() {
		Assert.assertEquals(EncryptionUtils.mask("abcdefghijklmnopqrst"), "ab***st");
		Assert.assertEquals(EncryptionUtils.mask(null), "***");
	}

	// ------------------------------------------------------------------ MaskedThrowable

	@Test
	public void anExceptionWithoutSecretsIsPassedThroughUnchanged() {
		Throwable plain = new IllegalStateException("driver exploded");

		Assert.assertSame(MaskedThrowable.of(plain), plain);
	}

	@Test
	public void anExceptionMessageWithASecretIsMaskedInTheCopy() {
		Throwable thrown = new RuntimeException("Login failed for url=jdbc:x password=hunter2 on host");

		Throwable masked = MaskedThrowable.of(thrown);

		Assert.assertNotSame(masked, thrown);
		Assert.assertFalse(masked.getMessage().contains("hunter2"), masked.getMessage());
		Assert.assertTrue(masked.toString().startsWith("java.lang.RuntimeException: "), masked.toString());
		Assert.assertEquals(masked.getStackTrace(), thrown.getStackTrace(), "the frames are kept");
	}

	@Test
	public void aSecretInTheCauseIsMaskedToo() {
		Throwable thrown = new RuntimeException("outer", new IllegalArgumentException("bad token=abc123def"));

		Throwable masked = MaskedThrowable.of(thrown);

		Assert.assertEquals(masked.getMessage(), "outer");
		Assert.assertNotNull(masked.getCause());
		Assert.assertFalse(masked.getCause().getMessage().contains("abc123def"), masked.getCause().getMessage());
	}

	// ------------------------------------------------------------------ the report

	private static final class TestReporter extends Reporter {
		@Override
		public long takeSnap() {
			return 0;
		}
	}

	@SuppressWarnings("unused")
	public void someTestMethod() {
	}

	@Test
	public void theExtentReportNeverShowsASecretFromAnUnexpectedFailure() throws Exception {
		File report = File.createTempFile("secret-masking", ".html");
		report.deleteOnExit();
		ExtentReports extent = new ExtentReports();
		extent.attachReporter(new ExtentSparkReporter(report.getAbsolutePath()));
		ExtentTest node = extent.createTest("secret-in-exception");
		Throwable thrown = new IllegalStateException("could not connect: password=hunter2");
		ITestNGMethod method = (ITestNGMethod) Proxy.newProxyInstance(ITestNGMethod.class.getClassLoader(),
				new Class<?>[] { ITestNGMethod.class }, (proxy, m, args) -> m.getReturnType() == int.class ? 1 : null);
		ITestResult result = (ITestResult) Proxy.newProxyInstance(ITestResult.class.getClassLoader(),
				new Class<?>[] { ITestResult.class }, (proxy, m, args) -> {
					switch (m.getName()) {
					case "getStatus": return ITestResult.FAILURE;
					case "getThrowable": return thrown;
					case "getMethod": return method;
					default: return m.getReturnType() == boolean.class ? Boolean.FALSE
							: m.getReturnType() == int.class ? Integer.valueOf(0)
							: m.getReturnType() == long.class ? Long.valueOf(0L) : null;
					}
				});
		Method testMethod = SecretMaskingHardeningTest.class.getDeclaredMethod("someTestMethod");

		Reporter.runWithNode(node, () -> new TestReporter().tearDownTest(testMethod, result));

		var log = node.getModel().getLogs().get(0);
		Assert.assertTrue(log.hasException());
		Assert.assertFalse(log.getException().getStackTrace().contains("hunter2"), log.getException().getStackTrace());
		Assert.assertTrue(log.getException().getStackTrace().contains("could not connect"),
				"the rest of the message stays readable");
	}
}
