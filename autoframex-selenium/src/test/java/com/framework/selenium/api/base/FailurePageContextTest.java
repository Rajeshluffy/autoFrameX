package com.framework.selenium.api.base;

import java.lang.reflect.Proxy;

import org.openqa.selenium.NoAlertPresentException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * What the report says about the page a step failed on: its URL and title, read without disturbing the browser. Reading the
 * URL while an alert is open would dismiss the alert (the W3C default), so an open alert is reported, not touched.
 */
public class FailurePageContextTest {

	private static final class FakePage extends RemoteWebDriver {
		final String url;
		final String title;
		final boolean alertOpen;
		final boolean dead;
		int urlReads;

		FakePage(String url, String title, boolean alertOpen, boolean dead) {
			this.url = url;
			this.title = title;
			this.alertOpen = alertOpen;
			this.dead = dead;
		}

		@Override
		public String getCurrentUrl() {
			urlReads++;
			if (dead) {
				throw new org.openqa.selenium.NoSuchSessionException("session deleted");
			}
			return url;
		}

		@Override
		public String getTitle() {
			return title;
		}

		@Override
		public WebDriver.TargetLocator switchTo() {
			return (WebDriver.TargetLocator) Proxy.newProxyInstance(WebDriver.TargetLocator.class.getClassLoader(),
					new Class<?>[] { WebDriver.TargetLocator.class }, (proxy, method, args) -> {
						if (method.getName().equals("alert")) {
							if (alertOpen) {
								return null;
							}
							throw new NoAlertPresentException("no alert");
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}
	}

	@Test
	public void theUrlAndTheTitleAreReported() {
		String text = FailurePageContext.describe(new FakePage("https://app.example/login", "Login", false, false));

		Assert.assertEquals(text, "Page at the failure: https://app.example/login | title: Login");
	}

	@Test
	public void anOpenAlertIsReportedAndLeftAlone() {
		FakePage page = new FakePage("https://app.example/x", "X", true, false);

		String text = FailurePageContext.describe(page);

		Assert.assertTrue(text.contains("alert"), text);
		Assert.assertEquals(page.urlReads, 0, "reading the URL would have dismissed the alert");
	}

	@Test
	public void aDeadBrowserIsSaidToBeUnreadableNotThrown() {
		String text = FailurePageContext.describe(new FakePage("x", "x", false, true));

		Assert.assertTrue(text.contains("not readable") && text.contains("NoSuchSessionException"), text);
	}

	@Test
	public void noBrowserMeansNoContext() {
		Assert.assertNull(FailurePageContext.describe(null));
	}

	@Test
	public void credentialsInTheUrlAreMaskedAndALongUrlIsCut() {
		String text = FailurePageContext.describe(new FakePage(
				"https://app.example/cb?token=SECRET-VALUE-12345&x=" + "a".repeat(600), "T", false, false));

		Assert.assertFalse(text.contains("SECRET-VALUE-12345"), text);
		Assert.assertTrue(text.length() < 450, "cut to a readable length: " + text.length());
	}
}
