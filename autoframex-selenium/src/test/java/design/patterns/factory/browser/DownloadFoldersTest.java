package design.patterns.factory.browser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.remote.SessionId;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * The download folder was {@code downloads/<id of the thread that built the options>}. The pool builds all its
 * pre-warmed drivers on its own start-up thread, so they shared one folder (and one set of file names); the id said
 * nothing about the thread that later downloads; a thread running many tests found the earlier tests' files; and thread
 * ids repeat from run to run, so a test could find a file left by an earlier run. Now each browser has its own.
 */
public class DownloadFoldersTest {

	@SuppressWarnings("unchecked")
	private static Path downloadDirOf(ChromeOptions options) {
		Map<String, Object> chromeOptions = (Map<String, Object>) options.asMap().get("goog:chromeOptions");
		Map<String, Object> prefs = (Map<String, Object>) chromeOptions.get("prefs");
		return Path.of((String) prefs.get("download.default_directory"));
	}

	private static RemoteWebDriver driverWithoutABrowser() {
		CommandExecutor stubHub = command -> {
			Response response = new Response(new SessionId("stub-session"));
			response.setState("success");
			response.setValue(Map.of("browserName", "chrome"));
			return response;
		};
		return new RemoteWebDriver(stubHub, new MutableCapabilities());
	}

	@Test
	public void everyBrowserGetsItsOwnFolderEvenWhenTheOptionsAreBuiltOnOneThread() {
		// The pool pre-warms its drivers one after the other on the thread that starts it.
		Set<Path> folders = new HashSet<>();
		for (int i = 0; i < 4; i++) {
			Path folder = downloadDirOf(ChromeBrowser.getInstance().getBrowserOptions());
			Assert.assertTrue(Files.isDirectory(folder), folder + " should exist");
			Assert.assertTrue(folders.add(folder), "two browsers were given the same download folder: " + folder);
		}
	}

	@Test
	public void theFoldersOfOneRunSitTogetherAndNeitherNamedByThreadNorReusedFromEarlierRuns() throws InterruptedException {
		AtomicReference<Path> fromOtherThread = new AtomicReference<>();
		Thread other = new Thread(() -> fromOtherThread.set(downloadDirOf(ChromeBrowser.getInstance().getBrowserOptions())),
				"options-test-thread");
		other.start();
		other.join();
		Path here = downloadDirOf(ChromeBrowser.getInstance().getBrowserOptions());

		Assert.assertEquals(here.getParent(), fromOtherThread.get().getParent(), "one folder per run, whoever built the options");
		Assert.assertNotEquals(here.getFileName().toString(), String.valueOf(Thread.currentThread().getId()),
				"a thread id is not a name: ids repeat from run to run");
		Assert.assertTrue(here.getParent().getFileName().toString().endsWith("-" + ProcessHandle.current().pid()),
				"the run's folder says which process made it: " + here);
	}

	@Test
	public void aBrowserCanBeAskedForItsFolder() throws IOException {
		RemoteWebDriver driver = driverWithoutABrowser();
		Path folder = Files.createTempDirectory("download-folders-test");
		try {
			Assert.assertTrue(DownloadFolders.of(driver).isEmpty(), "unknown until registered (a Grid session never is)");

			DownloadFolders.register(driver, folder);

			Assert.assertEquals(DownloadFolders.of(driver).orElseThrow(), folder);
			Assert.assertTrue(DownloadFolders.of(null).isEmpty());
		} finally {
			Files.deleteIfExists(folder);
		}
	}

	@Test
	public void clearingEmptiesTheFolderButKeepsIt() throws IOException {
		RemoteWebDriver driver = driverWithoutABrowser();
		Path folder = Files.createTempDirectory("download-folders-test");
		Files.writeString(folder.resolve("report.pdf"), "old");
		Files.createDirectories(folder.resolve("nested"));
		Files.writeString(folder.resolve("nested").resolve("more.csv"), "old");
		DownloadFolders.register(driver, folder);

		DownloadFolders.clear(driver);

		try (var left = Files.list(folder)) {
			Assert.assertEquals(left.toList(), List.of(), "what the previous test downloaded is gone");
		}
		Assert.assertTrue(Files.isDirectory(folder), "Chrome keeps downloading into the same folder");
		Files.deleteIfExists(folder);
	}

	@Test
	public void clearingABrowserWithNoFolderDoesNothing() {
		DownloadFolders.clear(driverWithoutABrowser());
		DownloadFolders.clear(null);
	}
}
