package com.framework.selenium.api.actions;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.openqa.selenium.By;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.DriverCommand;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.remote.SessionId;
import org.openqa.selenium.support.pagefactory.ElementLocator;
import org.openqa.selenium.support.pagefactory.internal.LocatingElementHandler;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.utils.StepReporter;
import com.framework.utils.WaitUtils;

/**
 * Describing an element for a log message touched the page: the tag name and two attributes, three round trips. For a
 * {@code @FindBy} element that is not on the page yet (the very case a wait is for) each of them looks the element up
 * again and blocks for the whole implicit wait, so a wait could spend 10 s before it began, and a failing click another
 * 10 s after it timed out. The message was also built whether or not it was needed, so every click, type and wait paid
 * for it. It is now built only when a step fails, and then with the implicit wait switched off.
 */
public class HiddenWaitTest {

	private static final class RecordingReporter implements StepReporter {
		final List<String> steps = new ArrayList<>();

		@Override
		public void reportStep(String desc, String status, boolean bSnap) {
			steps.add(status.toUpperCase() + ": " + desc);
		}

		@Override
		public void reportStep(String desc, String status) {
			reportStep(desc, status, true);
		}
	}

	/** A browser whose implicit wait is 10 s and can be read back, so a test can see what it was when the page was asked. */
	private static final class StubBrowser {
		final AtomicLong implicitMillis = new AtomicLong(10_000);
		final RemoteWebDriver driver;

		StubBrowser() {
			CommandExecutor executor = command -> {
				Response response = new Response(new SessionId("stub-session"));
				response.setState("success");
				if (DriverCommand.SET_TIMEOUT.equals(command.getName())
						&& command.getParameters().containsKey("implicit")) {
					implicitMillis.set(((Number) command.getParameters().get("implicit")).longValue());
					response.setValue(null);
				} else if (DriverCommand.GET_TIMEOUTS.equals(command.getName())) {
					response.setValue(Map.of("implicit", implicitMillis.get(), "pageLoad", 300_000L, "script", 30_000L));
				} else {
					response.setValue(Map.of("browserName", "chrome"));
				}
				return response;
			};
			driver = new RemoteWebDriver(executor, new MutableCapabilities());
		}
	}

	/** A real element's stand-in: counts how often the page is asked about it. */
	private static WebElement countingElement(AtomicInteger pageReads) {
		return (WebElement) Proxy.newProxyInstance(WebElement.class.getClassLoader(), new Class<?>[] { WebElement.class },
				(proxy, method, args) -> {
					switch (method.getName()) {
					case "getTagName":
					case "getAttribute":
						pageReads.incrementAndGet();
						return "div";
					case "click":
					case "clear":
					case "sendKeys":
						return null;
					case "isDisplayed":
					case "isEnabled":
						return Boolean.TRUE;
					default:
						throw new UnsupportedOperationException(method.getName());
					}
				});
	}

	/** What a {@code @FindBy} field holds: looks the element up (and so waits for the implicit wait) on every call. */
	private static WebElement lazyElement(StubBrowser browser, List<Long> implicitWaitAtEachLookup) {
		ElementLocator locator = new ElementLocator() {
			@Override
			public WebElement findElement() {
				implicitWaitAtEachLookup.add(browser.implicitMillis.get());
				throw new org.openqa.selenium.NoSuchElementException("not on the page yet");
			}

			@Override
			public List<WebElement> findElements() {
				implicitWaitAtEachLookup.add(browser.implicitMillis.get());
				return List.of();
			}

			@Override
			public String toString() {
				return "Locator " + By.id("late-arrival");
			}
		};
		return (WebElement) Proxy.newProxyInstance(WebElement.class.getClassLoader(),
				new Class<?>[] { WebElement.class }, new LocatingElementHandler(locator));
	}

	private static ElementWaiter waiterReturning(WebElement found) {
		return new ElementWaiter() {
			@Override
			public org.openqa.selenium.support.ui.WebDriverWait getWait(int timeoutInSeconds) {
				throw new UnsupportedOperationException();
			}

			@Override
			public <T> T waitFor(ExpectedCondition<T> condition, String errorMessage) {
				return null;
			}

			@Override
			public <T> T waitFor(ExpectedCondition<T> condition, int timeoutInSeconds, String errorMessage) {
				return null;
			}

			@Override
			public WebElement waitForClickable(WebElement ele) {
				return found;
			}

			@Override
			public WebElement waitForVisibility(WebElement element) {
				return found;
			}
		};
	}

	@Test
	public void aLazyElementIsDescribedWithTheImplicitWaitOffAndByItsLocator() {
		StubBrowser browser = new StubBrowser();
		List<Long> implicitWaitAtLookup = new ArrayList<>();
		WebElement lazy = lazyElement(browser, implicitWaitAtLookup);

		String description = ElementSupport.describe(browser.driver, lazy);

		Assert.assertFalse(implicitWaitAtLookup.isEmpty(), "the stub should have been asked");
		Assert.assertEquals(implicitWaitAtLookup.stream().filter(ms -> ms != 0).count(), 0L,
				"every lookup made while describing ran with the implicit wait on (10 s each): " + implicitWaitAtLookup);
		Assert.assertEquals(browser.implicitMillis.get(), 10_000L, "the implicit wait is put back afterwards");
		Assert.assertTrue(description.contains("late-arrival"), description);
	}

	@Test
	public void aFailedClickOnAnElementThatIsNotThereDoesNotWaitAgainToNameIt() {
		RecordingReporter reporter = new RecordingReporter();
		StubBrowser browser = new StubBrowser();
		List<Long> implicitWaitAtLookup = new ArrayList<>();
		WebElement lazy = lazyElement(browser, implicitWaitAtLookup);
		ClickActions click = new ClickActions(() -> browser.driver, reporter, waiterReturning(null), null);

		try {
			click.clickWithNoSnap(lazy);
		} catch (RuntimeException expected) {
			// orFail throws once the step is reported as failed
		}

		Assert.assertEquals(implicitWaitAtLookup.stream().filter(ms -> ms != 0).count(), 0L, implicitWaitAtLookup.toString());
		Assert.assertTrue(reporter.steps.stream().anyMatch(s -> s.startsWith("FAIL") && s.contains("Element not clickable")
				&& s.contains("late-arrival")), reporter.steps.toString());
	}

	@Test
	public void aSuccessfulClickDoesNotReadThePageToBuildAMessageItNeverShows() {
		AtomicInteger pageReads = new AtomicInteger();
		WebElement element = countingElement(pageReads);
		ClickActions click = new ClickActions(() -> null, new RecordingReporter(), waiterReturning(element), null);

		click.clickWithNoSnap(element);

		Assert.assertEquals(pageReads.get(), 0, "tag name and attributes were read for a message nobody saw");
	}

	@Test
	public void aSuccessfulTypeDoesNotReadThePageToBuildAMessageItNeverShows() {
		AtomicInteger pageReads = new AtomicInteger();
		WebElement element = countingElement(pageReads);
		TypeActions type = new TypeActions(new RecordingReporter(), waiterReturning(element));

		type.type(element, "hello");
		type.clear(element);

		Assert.assertEquals(pageReads.get(), 0);
	}

	@Test
	public void aFailedTypeNamesTheElementWithoutWaiting() {
		RecordingReporter reporter = new RecordingReporter();
		StubBrowser browser = new StubBrowser();
		List<Long> implicitWaitAtLookup = new ArrayList<>();
		WebElement lazy = lazyElement(browser, implicitWaitAtLookup);
		TypeActions type = new TypeActions(() -> browser.driver, reporter, waiterReturning(null));

		try {
			type.type(lazy, "hello");
		} catch (RuntimeException expected) {
			// orFail throws once the step is reported as failed
		}

		Assert.assertEquals(implicitWaitAtLookup.stream().filter(ms -> ms != 0).count(), 0L, implicitWaitAtLookup.toString());
		Assert.assertTrue(reporter.steps.stream().anyMatch(s -> s.startsWith("FAIL") && s.contains("late-arrival")),
				reporter.steps.toString());
	}

	@Test
	public void theTimeoutMessageIsOnlyBuiltWhenTheWaitTimesOut() {
		RecordingReporter reporter = new RecordingReporter();
		StubBrowser browser = new StubBrowser();
		AtomicInteger built = new AtomicInteger();

		String found = WaitUtils.waitFor(browser.driver, reporter, (ExpectedCondition<String>) d -> "ready", 1,
				() -> "message " + built.incrementAndGet());
		Assert.assertEquals(found, "ready");
		Assert.assertEquals(built.get(), 0, "the message was built although the wait succeeded");

		String timedOut = WaitUtils.waitFor(browser.driver, reporter, (ExpectedCondition<String>) d -> null, 1,
				() -> "message " + built.incrementAndGet());
		Assert.assertNull(timedOut);
		Assert.assertEquals(built.get(), 1);
		Assert.assertTrue(reporter.steps.stream().anyMatch(s -> s.contains("message 1 after 1 seconds")), reporter.steps.toString());
	}
}
