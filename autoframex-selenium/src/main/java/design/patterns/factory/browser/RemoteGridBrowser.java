package design.patterns.factory.browser;

import java.net.MalformedURLException;
import java.net.URL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.openqa.selenium.Capabilities;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.RemoteWebDriver;

import com.framework.config.data.ConfigResolver;
import com.framework.utils.EncryptionUtils;

/**
 * Routes driver creation through a Selenium Grid hub.
 *
 * <p>Used by the {@code GRID_CHROME}, {@code GRID_FIREFOX}, and
 * {@code GRID_EDGE} {@link BrowserType} enum constants, and by
 * {@link BrowserRegistry}'s built-in providers of the same names.
 *
 * <p>Two constructors, two different sources for the hub URL:
 * <ul>
 *   <li>{@link #RemoteGridBrowser(String, String)} — hub URL supplied directly
 *       (used by {@link BrowserRegistry}'s providers, which receive it from
 *       {@code PoolConfig.getGridHubUrl()} at driver-creation time). This is
 *       the path every real test suite in this repo goes through, and it
 *       never reads any configuration.</li>
 *   <li>{@link #RemoteGridBrowser(String)} — no URL supplied; resolved inside
 *       {@link #launchBrowser(Capabilities)} from the {@code gridHubUrl} parameter / {@code GRID_HUB_URL} /
 *       {@code -DgridHubUrl}, else {@value #DEFAULT_HUB_URL}. Not the project's properties file: the generic
 *       browser layer no longer reads the project configuration (that is {@code DriverPoolManager}'s job).
 *       Kept only for backward compatibility with a caller holding a raw
 *       {@code BrowserType} enum constant (whose {@code GRID_*} constants are
 *       still bound with this 1-arg constructor) and calling
 *       {@code .launchBrowser()} directly, bypassing the pool.</li>
 * </ul>
 *
 * <h3>Grid compatibility</h3>
 * <ul>
 *   <li>Selenium Grid 4 standalone/hub: {@code http://host:4444}</li>
 *   <li>Selenium Grid 3 (legacy): {@code http://host:4444/wd/hub}</li>
 * </ul>
 *
 * @author Framework Team
 * @version 1.0
 */
public class RemoteGridBrowser implements Browser {

    private static final Logger logger = LoggerFactory.getLogger(RemoteGridBrowser.class);

    /** Lower-case browser name used to select the right capability options. */
    private final String browserName;

    /** The hub URL when nothing is configured (the default of {@code autoFrameX.grid.hub.url}). */
    static final String DEFAULT_HUB_URL = "http://localhost:4444/wd/hub";

    /** Hub URL supplied at construction time; {@code null} means "resolve from {@code gridHubUrl} / {@code GRID_HUB_URL}." */
    private final String gridHubUrl;

    public RemoteGridBrowser(String browserName) {
        this.browserName = browserName.toLowerCase();
        this.gridHubUrl = null;
    }

    /** Preferred constructor — hub URL supplied directly. */
    public RemoteGridBrowser(String browserName, String gridHubUrl) {
        this.browserName = browserName.toLowerCase();
        this.gridHubUrl = gridHubUrl;
    }

    @Override
    public RemoteWebDriver launchBrowser() {
        return launchBrowser(null);
    }

    @Override
    public RemoteWebDriver launchBrowser(Capabilities capabilities) {
        String hubUrl = gridHubUrl != null ? gridHubUrl
                : ConfigResolver.resolveString("gridHubUrl", "GRID_HUB_URL", null, DEFAULT_HUB_URL);
        try {
            MutableCapabilities options = buildOptions();
            if (capabilities != null) {
                options = options.merge(capabilities);
            }
            logger.info("Connecting to Selenium Grid: " + EncryptionUtils.maskSensitiveValues(hubUrl)
                    + " [browser=" + browserName + "]");
            RemoteWebDriver driver = new RemoteWebDriver(new URL(hubUrl), options);
            useLocalFileUploads(driver);
            return driver;
        } catch (MalformedURLException e) {
            throw new RuntimeException(
                "Invalid Selenium Grid hub URL: '" + EncryptionUtils.maskSensitiveValues(hubUrl) + "'. "
                + "Set autoFrameX.grid.hub.url in frameworkConfig.properties "
                + "(or pass -DgridHubUrl=<url> / set GRID_HUB_URL when no PoolConfig is involved).", e);
        }
    }

    /**
     * Makes {@code sendKeys("/path/to/file")} on a file input upload the file from this machine to the node.
     * Without a file detector the path is sent as plain text, the node looks for it on its own disk, and the
     * upload fails with "file not found" (or, before the fallback was closed off, drove a Robot on the runner).
     */
    static void useLocalFileUploads(RemoteWebDriver driver) {
        driver.setFileDetector(new org.openqa.selenium.remote.LocalFileDetector());
    }

    private MutableCapabilities buildOptions() {
        switch (browserName) {
            case "firefox":           return new FirefoxOptions();
            case "edge":
            case "microsoftedge":     return new EdgeOptions();
            case "chrome":
            default:                  return new ChromeOptions();
        }
    }
}
