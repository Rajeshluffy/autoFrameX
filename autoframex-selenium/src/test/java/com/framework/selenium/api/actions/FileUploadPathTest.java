package com.framework.selenium.api.actions;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.openqa.selenium.WebElement;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.framework.utils.StepReporter;

/**
 * A file that does not exist on this machine cannot be uploaded, whatever the element is. The upload used to hand the
 * path to {@code sendKeys}, and when the browser refused it (as it does for a missing file) fall through to the OS
 * dialog: click the control, paste the path with a Robot, press Enter, on whatever window had focus. A typo in a path
 * could type into another application. Now the path is checked first and the step fails naming it.
 */
public class FileUploadPathTest {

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

	private Path folder;
	private Path realFile;

	@BeforeClass
	public void makeFile() throws IOException {
		folder = Files.createTempDirectory("upload-path-test");
		realFile = Files.writeString(folder.resolve("report.txt"), "data");
	}

	@AfterClass(alwaysRun = true)
	public void cleanUp() throws IOException {
		Files.deleteIfExists(realFile);
		Files.deleteIfExists(folder);
	}

	private static WebElement element(List<String> typed, AtomicInteger sendKeysCalls, boolean refuse) {
		return (WebElement) Proxy.newProxyInstance(WebElement.class.getClassLoader(), new Class<?>[] { WebElement.class },
				(proxy, method, args) -> {
					if ("sendKeys".equals(method.getName())) {
						sendKeysCalls.incrementAndGet();
						typed.add(String.valueOf(((CharSequence[]) args[0])[0]));
						if (refuse) {
							throw new IllegalArgumentException("not a file input");
						}
						return null;
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	private static ElementClicker clicker(AtomicInteger clicks) {
		return new ElementClicker() {
			@Override
			public void clickWithJs(WebElement ele) {
				clicks.incrementAndGet();
			}

			@Override
			public void hoverAndClick(WebElement ele) {
				clicks.incrementAndGet();
			}
		};
	}

	@Test
	public void aMissingFileFailsTheStepBeforeAnythingIsTypedOrClicked() {
		RecordingReporter reporter = new RecordingReporter();
		AtomicInteger clicks = new AtomicInteger();
		AtomicInteger sendKeys = new AtomicInteger();
		// Local browser (not remote): this is the case that used to reach the Robot.
		FileUploadActions upload = new FileUploadActions(reporter, clicker(clicks), e -> false);
		String missing = folder.resolve("no-such-file.pdf").toString();

		upload.fileUpload(element(new ArrayList<>(), sendKeys, true), missing);
		upload.fileUploadWithJs(element(new ArrayList<>(), sendKeys, true), missing);

		Assert.assertEquals(sendKeys.get(), 0, "nothing is sent to the browser for a file that is not there");
		Assert.assertEquals(clicks.get(), 0, "no dialog was opened, so no keystrokes can go astray");
		long failures = reporter.steps.stream()
				.filter(s -> s.startsWith("FAIL") && s.contains("no-such-file.pdf") && s.contains("not found")).count();
		Assert.assertEquals(failures, 2, reporter.steps.toString());
	}

	@Test
	public void aFolderIsNotAFile() {
		RecordingReporter reporter = new RecordingReporter();
		AtomicInteger sendKeys = new AtomicInteger();
		FileUploadActions upload = new FileUploadActions(reporter, clicker(new AtomicInteger()), e -> false);

		upload.fileUpload(element(new ArrayList<>(), sendKeys, false), folder.toString());

		Assert.assertEquals(sendKeys.get(), 0);
		Assert.assertTrue(reporter.steps.get(0).startsWith("FAIL"), reporter.steps.toString());
	}

	@Test
	public void aBlankPathFailsTheStep() {
		RecordingReporter reporter = new RecordingReporter();
		AtomicInteger sendKeys = new AtomicInteger();
		FileUploadActions upload = new FileUploadActions(reporter, clicker(new AtomicInteger()), e -> false);

		upload.fileUpload(element(new ArrayList<>(), sendKeys, false), null);
		upload.fileUpload(element(new ArrayList<>(), sendKeys, false), "  ");

		Assert.assertEquals(sendKeys.get(), 0);
		Assert.assertEquals(reporter.steps.stream().filter(s -> s.startsWith("FAIL")).count(), 2, reporter.steps.toString());
	}

	@Test
	public void anExistingFileIsSentToTheInputAsAnAbsolutePath() {
		RecordingReporter reporter = new RecordingReporter();
		List<String> typed = new ArrayList<>();
		FileUploadActions upload = new FileUploadActions(reporter, clicker(new AtomicInteger()), e -> false);

		upload.fileUpload(element(typed, new AtomicInteger(), false), realFile.toString());

		Assert.assertEquals(typed, List.of(realFile.toAbsolutePath().toString()));
		Assert.assertTrue(reporter.steps.get(0).startsWith("PASS"), reporter.steps.toString());
	}

	@Test
	public void aRelativePathIsSentAsAbsoluteBecauseTheBrowserDoesNotShareOurWorkingFolder() throws IOException {
		RecordingReporter reporter = new RecordingReporter();
		List<String> typed = new ArrayList<>();
		FileUploadActions upload = new FileUploadActions(reporter, clicker(new AtomicInteger()), e -> false);
		Path inHere = Files.createTempFile(new File("").getAbsoluteFile().toPath(), "relative-upload", ".txt");
		try {
			upload.fileUploadWithJs(element(typed, new AtomicInteger(), false), inHere.getFileName().toString());
		} finally {
			Files.deleteIfExists(inHere);
		}

		Assert.assertEquals(typed.size(), 1, reporter.steps.toString());
		Assert.assertTrue(new File(typed.get(0)).isAbsolute(), typed.get(0));
		Assert.assertEquals(typed.get(0), inHere.toAbsolutePath().toString());
	}
}
