package design.patterns.factory.browser;

import org.openqa.selenium.Capabilities;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.remote.RemoteWebDriver;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class ChromeBrowser implements Browser {

	private static final ChromeBrowser INSTANCE = new ChromeBrowser(null);

	/** The pool's headless setting; {@code null} = not configured, so {@code -Dheadless} / {@code HEADLESS} decide. */
	private final Boolean configuredHeadless;

	private ChromeBrowser(Boolean configuredHeadless) {
		this.configuredHeadless = configuredHeadless;
	}

	public static ChromeBrowser getInstance() {
		return INSTANCE;
	}

	/** A provider that follows the pool's headless setting; the shared instance when the pool has none. */
	public static ChromeBrowser forConfig(design.patterns.object.pool.PoolConfig config) {
		return config == null || config.getHeadless() == null ? INSTANCE : new ChromeBrowser(config.getHeadless());
	}

	/**
	 * 
	 */
	@Override
	public RemoteWebDriver launchBrowser() {
		return launch(getBrowserOptions());
	}

	@Override
	public RemoteWebDriver launchBrowser(Capabilities capabilities) {
		ChromeOptions options = getBrowserOptions();
		if (capabilities != null) {
			options.merge(capabilities);
		}
		return launch(options);
	}

	/** Starts Chrome and remembers its download folder, so a test can ask for it ({@link DownloadFolders#of}). */
	private static RemoteWebDriver launch(ChromeOptions options) {
		ChromeDriver driver = new ChromeDriver(options);
		DownloadFolders.register(driver, downloadFolderOf(options));
		return driver;
	}

	private static java.nio.file.Path downloadFolderOf(ChromeOptions options) {
		Object chromeOptions = options.asMap().get("goog:chromeOptions");
		if (chromeOptions instanceof Map<?, ?> chrome && chrome.get("prefs") instanceof Map<?, ?> prefs
				&& prefs.get("download.default_directory") instanceof String dir) {
			return java.nio.file.Path.of(dir);
		}
		return null;
	}

	/** Package-private (not {@code private}) so same-package unit tests can inspect
	 * the built {@link ChromeOptions} without launching a real Chrome process. */
	ChromeOptions getBrowserOptions() {
		// 1. Initialize Options first
		ChromeOptions options = new ChromeOptions();

		// 2. Define Preferences (To disable popups, password saves, and notifications)
		Map<String, Object> prefs = new HashMap<>();
		prefs.put("credentials_enable_service", false);
		prefs.put("profile.password_manager_enabled", false);
		prefs.put("profile.password_manager_leak_detection", false); // Suppress "Change your password" breach popup
		prefs.put("profile.default_content_setting_values.notifications", 2); // 2 means Block
		
		// One download folder per browser (see DownloadFolders). It used to be keyed on the thread that built the
		// options, which is the pool's start-up thread for every pre-warmed driver, not the thread that downloads.
		prefs.put("download.default_directory", DownloadFolders.newFolder().toString());
		prefs.put("download.prompt_for_download", false); // Automatically download without prompting
		prefs.put("download.directory_upgrade", true);
		prefs.put("safebrowsing.enabled", true);
		// Switching off Chrome's dangerous-file warnings is only for non-production runs (see BrowserSecurityPolicy).
		prefs.put("safebrowsing.disable_download_protection", BrowserSecurityPolicy.relaxedDownloads());
		prefs.put("profile.default_content_settings.popups", 0); // Disable Save As popups
		
		// Handle Multiple Downloads permission for different Chrome versions
		prefs.put("profile.default_content_setting_values.automatic_downloads", 1); 
		prefs.put("profile.default_content_settings.automatic_downloads", 1); 
		prefs.put("profile.content_settings.exceptions.automatic_downloads.*.setting", 1);

		options.setExperimentalOption("prefs", prefs);

		// 3. Remove "Chrome is being controlled by automated test software" bar
		options.setExperimentalOption("excludeSwitches", Collections.singletonList("enable-automation"));
		options.setExperimentalOption("useAutomationExtension", false);

		// Performance optimizations
		options.addArguments("--disable-extensions");
		options.addArguments("--disable-popup-blocking");
		options.addArguments("--disable-infobars");
		options.addArguments("--disable-dev-shm-usage");
		if (BrowserSecurityPolicy.noSandbox()) { // CI/containers only unless overridden - see BrowserSecurityPolicy
			options.addArguments("--no-sandbox");
		}
		options.addArguments("--disable-gpu");
		// No fixed --remote-debugging-port: chromedriver auto-assigns a free port per
		// instance. A hardcoded port made concurrent pool instances (parallel="classes"/
		// "instances") collide on the same DevTools port, causing SessionNotCreatedException
		// ("disconnected: unable to connect to renderer") for every instance but the first.
		options.addArguments("--remote-allow-origins=*"); // Fixes ConnectionFailedException in newer Selenium versions
		// --guest removed: guest mode bypasses setExperimentalOption("prefs") settings,
		// which breaks download.prompt_for_download and automatic_downloads preferences

		// Headless mode from environment
		if (isHeadlessMode()) {
			options.addArguments("--headless=new");
			options.addArguments("--window-size=1920,1080");
		}

		// Disable password breach detection popup ("Change your password — found in data breach")
		options.addArguments("--disable-features=PasswordLeakDetection");

		// Logging
		options.addArguments("--log-level=3");
		options.setAcceptInsecureCerts(BrowserSecurityPolicy.acceptInsecureCerts()); // not for production runs
		options.addArguments("--start-maximized");
		options.addArguments("--disable-notifications");
		// options.addArguments("--incognito");

		return options;
	}

	/**
	 * Checks if headless mode should be enabled.
	 * 
	 * @return true if headless mode enabled
	 */
	private boolean isHeadlessMode() {
		if (configuredHeadless != null) {
			return configuredHeadless;
		}
		String headless = System.getProperty("headless",
				System.getenv("HEADLESS"));
		return "true".equalsIgnoreCase(headless);
	}

}