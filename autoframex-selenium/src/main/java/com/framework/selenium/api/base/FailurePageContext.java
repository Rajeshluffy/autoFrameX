package com.framework.selenium.api.base;

import org.openqa.selenium.NoAlertPresentException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.remote.RemoteWebDriver;

import com.framework.utils.EncryptionUtils;

/**
 * Describes the page a step failed on, for the line the report writes under a failed step.
 *
 * <p>Reading the URL while an alert, confirm or prompt is open would dismiss it (the W3C default), which could cancel the
 * very dialog the test was about to answer, so an open alert is reported without being touched.
 */
final class FailurePageContext {

    private static final int MAX_URL_CHARS = 300;
    private static final int MAX_TITLE_CHARS = 100;

    private FailurePageContext() {}

    /** @return the sentence for the report, or {@code null} when there is no browser to ask */
    static String describe(RemoteWebDriver driver) {
        if (driver == null) {
            return null;
        }
        if (alertIsOpen(driver)) {
            return "Page at the failure: an alert is open (left untouched, so the page was not read)";
        }
        try {
            String url = cut(EncryptionUtils.maskSensitiveValues(driver.getCurrentUrl()), MAX_URL_CHARS);
            String title = cut(driver.getTitle(), MAX_TITLE_CHARS);
            return "Page at the failure: " + url + " | title: " + title;
        } catch (RuntimeException e) {
            return "Page at the failure: not readable (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static boolean alertIsOpen(WebDriver driver) {
        try {
            driver.switchTo().alert();
            return true;
        } catch (NoAlertPresentException e) {
            return false;
        } catch (RuntimeException e) {
            return false;   // no session, or no alert support: reading the page will say so
        }
    }

    private static String cut(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
