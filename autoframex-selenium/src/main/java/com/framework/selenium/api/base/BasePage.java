package com.framework.selenium.api.base;

import java.util.List;
import java.util.function.Supplier;

import org.openqa.selenium.By;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.PageFactory;
import org.openqa.selenium.support.pagefactory.DefaultElementLocatorFactory;

import design.patterns.object.pool.DriverPoolManager;

/**
 * Abstract base class for all Page Objects in the framework.
 *
 * Hierarchy: Reporter → SeleniumBase → BasePage → ConcretePageClass
 *
 * Usage:
 * <pre>
 * public class LoginPage extends BasePage {
 *
 *     {@literal @}FindBy(id = "username")
 *     private WebElement usernameField;
 *
 *     public LoginPage() { super(); }
 *
 *     {@literal @}Override
 *     public boolean isLoaded() { return usernameField.isDisplayed(); }
 *
 *     public void login(String user, String pass) {
 *         clearAndType(usernameField, user);
 *         clearAndType(passwordField, pass);
 *         click(submitButton);
 *     }
 * }
 * </pre>
 */
public abstract class BasePage extends SeleniumBase {

    // Initialises @FindBy / @FindBys fields via PageFactory.
    // Must be called from every concrete page-object constructor via super().
    //
    // The elements are bound to "whichever browser the calling thread has when the element is used", not to the browser
    // of the thread that built the page. They used to be bound at construction (PageFactory.initElements(driver, this)),
    // so a page built on one thread and used on another (a field of a class that parallel methods share) drove the wrong
    // browser, a page kept from an earlier test drove a browser the pool had since given to someone else, and a page could
    // not be built before the thread had a browser at all.
    protected BasePage() {
        initElementsForCurrentThread(this, () -> DriverPoolManager.getInstance().getDriver());
    }

    static void initElementsForCurrentThread(Object page, Supplier<? extends SearchContext> browserOfCallingThread) {
        PageFactory.initElements(new DefaultElementLocatorFactory(new ThreadBoundSearchContext(browserOfCallingThread)), page);
    }

    /** A search context that looks every element up in the browser the calling thread has at that moment. */
    private static final class ThreadBoundSearchContext implements SearchContext {

        private final Supplier<? extends SearchContext> browserOfCallingThread;

        ThreadBoundSearchContext(Supplier<? extends SearchContext> browserOfCallingThread) {
            this.browserOfCallingThread = browserOfCallingThread;
        }

        private SearchContext browser() {
            SearchContext browser = browserOfCallingThread.get();
            if (browser == null) {
                throw new IllegalStateException("No browser is bound to thread '" + Thread.currentThread().getName()
                        + "': a page element was used before the test borrowed one.");
            }
            return browser;
        }

        @Override
        public List<WebElement> findElements(By by) {
            return browser().findElements(by);
        }

        @Override
        public WebElement findElement(By by) {
            return browser().findElement(by);
        }
    }

    // =========================================================================
    // Core page contract
    // =========================================================================

    // Returns true when the page has fully loaded and its key element is visible.
    // Implement in every page class to act as a readiness guard before interaction.
    public abstract boolean isLoaded();

    // =========================================================================
    // Driver access
    // =========================================================================

    // Returns the WebDriver for the current thread.
    // Prefer inherited action methods (click, clearAndType, etc.) over raw driver access.
    protected RemoteWebDriver driver() {
        return DriverPoolManager.getInstance().getDriver();
    }

    // =========================================================================
    // Navigation helpers
    // =========================================================================

    protected void navigate(String url) {
        driver().get(url);
    }

    protected String currentUrl() {
        return driver().getCurrentUrl();
    }

    protected String pageTitle() {
        return driver().getTitle();
    }
}
