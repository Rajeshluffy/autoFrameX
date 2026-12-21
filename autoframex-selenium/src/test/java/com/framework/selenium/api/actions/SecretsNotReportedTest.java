package com.framework.selenium.api.actions;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.selenium.api.actions.ApiCaptureActions.CapturedApi;
import com.framework.utils.StepReporter;

/**
 * What the report may say about text typed into a field and about request URLs. A password typed with
 * {@code clearAndType} used to be written into the Extent report as "Typed text: ...", a click on a filled
 * password box wrote its value, and a captured request's URL kept {@code ?access_token=...} even with
 * {@code maskSecrets=true}. No browser: the elements and the reporter are stubs.
 */
public class SecretsNotReportedTest {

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

		String joined() {
			return String.join("\n", steps);
		}
	}

	/** Hands back the element it is asked to wait for, at once. */
	private static final class ImmediateWaiter implements ElementWaiter {
		@Override
		public WebDriverWait getWait(int timeoutInSeconds) {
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
			return ele;
		}

		@Override
		public WebElement waitForVisibility(WebElement element) {
			return element;
		}
	}

	/**
	 * A field with the given attributes. {@code staleAfterTyping}: every call after {@code sendKeys} throws, as it
	 * does when Enter or Tab has moved the browser to another page.
	 */
	private static WebElement field(Map<String, String> attributes, String text, boolean staleAfterTyping) {
		boolean[] typed = { false };
		return (WebElement) Proxy.newProxyInstance(WebElement.class.getClassLoader(), new Class<?>[] { WebElement.class },
				(proxy, method, args) -> {
					if (typed[0] && staleAfterTyping) {
						throw new StaleElementReferenceException("the page moved on");
					}
					switch (method.getName()) {
					case "getAttribute": return attributes.get((String) args[0]);
					case "getText": return text;
					case "sendKeys": typed[0] = true; return null;
					case "isEnabled": return true;
					default: return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
					}
				});
	}

	// ------------------------------------------------------------------ typed text

	@Test
	public void textTypedIntoAPasswordFieldIsNotWrittenToTheReport() {
		RecordingReporter reporter = new RecordingReporter();

		new TypeActions(reporter, new ImmediateWaiter()).clearAndType(field(Map.of("type", "password"), "", false), "S3cret!");

		Assert.assertFalse(reporter.joined().contains("S3cret!"), reporter.joined());
		Assert.assertTrue(reporter.joined().contains("Typed text: ***"), reporter.joined());
	}

	@Test
	public void aFieldWhoseNameSaysItIsASecretIsTreatedTheSame() {
		for (String name : new String[] { "userPassword", "pwd", "api_token", "cardCVV", "clientSecret" }) {
			RecordingReporter reporter = new RecordingReporter();

			new TypeActions(reporter, new ImmediateWaiter()).clearAndType(field(Map.of("type", "text", "name", name), "", false),
					"value-" + name);

			Assert.assertFalse(reporter.joined().contains("value-" + name), name + " -> " + reporter.joined());
		}
	}

	@Test
	public void anOrdinaryFieldStillShowsWhatWasTyped() {
		RecordingReporter reporter = new RecordingReporter();

		new TypeActions(reporter, new ImmediateWaiter()).clearAndType(
				field(Map.of("type", "text", "id", "firstName", "name", "first"), "", false), "Alice");

		Assert.assertTrue(reporter.joined().contains("Typed text: Alice"), reporter.joined());
	}

	@Test
	public void typeAndEnterIntoAnOrdinaryFieldStillShowsTheTextEvenThoughThePageMovesOn() {
		RecordingReporter reporter = new RecordingReporter();
		WebElement search = field(Map.of("type", "search", "name", "q"), "", true);

		new TypeActions(reporter, new ImmediateWaiter()).typeAndEnter(search, "laptops");

		Assert.assertTrue(reporter.joined().contains("Typed and entered: laptops"), reporter.joined());
	}

	@Test
	public void aFieldThatCannotBeReadIsTreatedAsASecret() {
		WebElement unreadable = (WebElement) Proxy.newProxyInstance(WebElement.class.getClassLoader(),
				new Class<?>[] { WebElement.class }, (proxy, method, args) -> {
					throw new StaleElementReferenceException("gone");
				});

		Assert.assertTrue(ElementSupport.isSensitive(unreadable));
		Assert.assertEquals(ElementSupport.reportable(unreadable, "typed"), "***");
	}

	// ------------------------------------------------------------------ clicking

	@Test
	public void clickingAFilledPasswordBoxDoesNotReportItsValue() {
		RecordingReporter reporter = new RecordingReporter();
		WebElement password = field(Map.of("type", "password", "value", "S3cret!"), "", false);

		new ClickActions(() -> null, reporter, new ImmediateWaiter(), null).click(password);

		Assert.assertFalse(reporter.joined().contains("S3cret!"), reporter.joined());
	}

	@Test
	public void clickingAnOrdinaryInputStillReportsItsValue() {
		Assert.assertEquals(ElementSupport.safeGetText(field(Map.of("type", "text", "value", "Save"), "", false)), "Save");
	}

	// ------------------------------------------------------------------ API capture

	@Test
	public void aTokenInACapturedUrlIsMaskedWhenSecretsAreMasked() {
		String url = "https://x.io/cb?access_token=abc123def&page=2";

		String masked = ApiCaptureActions.buildCurl("GET", url, new LinkedHashMap<>(), null, true);
		String raw = ApiCaptureActions.buildCurl("GET", url, new LinkedHashMap<>(), null, false);

		Assert.assertFalse(masked.contains("abc123def"), masked);
		Assert.assertTrue(masked.contains("page=2"), "the rest of the URL is kept: " + masked);
		Assert.assertTrue(raw.contains("abc123def"), "unmasked when not asked: the files are for replay");
	}

	@Test
	public void theCollectedFileHeaderLineMasksTheUrlToo() throws Exception {
		Path dir = Files.createTempDirectory("secrets-not-reported");
		CapturedApi api = new CapturedApi(1, "r1", "GET", "https://x.io/cb?access_token=abc123def&page=2", "XHR",
				Map.of(), null, false);

		ApiCaptureActions.writeCaptureFiles(dir.resolve("t"), List.of(api), true, "label");

		String collected = Files.readString(dir.resolve("t").resolve(ApiCaptureActions.COLLECTED_FILE));
		Assert.assertFalse(collected.contains("abc123def"), collected);
		Assert.assertTrue(collected.contains("page=2"), collected);
	}
}
