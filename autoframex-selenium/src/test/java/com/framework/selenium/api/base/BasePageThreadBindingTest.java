package com.framework.selenium.api.base;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

import org.openqa.selenium.By;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.FindBy;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

/**
 * A page object looked its {@code @FindBy} elements up in the browser of the thread that constructed it. Built on
 * one thread and used on another (a field of a test class that parallel methods share, or a page kept from an earlier
 * test, whose pooled browser has since gone to another one) it drove the wrong browser; and it could not be built at
 * all before the thread had a browser. The elements now look themselves up in the browser of the thread that uses them.
 */
public class BasePageThreadBindingTest {

	/** A "browser" that names itself in the text of the element it finds. */
	private static SearchContext browserCalled(String name) {
		return (SearchContext) Proxy.newProxyInstance(SearchContext.class.getClassLoader(), new Class<?>[] { SearchContext.class },
				(proxy, method, args) -> {
					if ("findElement".equals(method.getName())) {
						return element(name);
					}
					if ("findElements".equals(method.getName())) {
						return List.of(element(name));
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	private static WebElement element(String browserName) {
		return (WebElement) Proxy.newProxyInstance(WebElement.class.getClassLoader(), new Class<?>[] { WebElement.class },
				(proxy, method, args) -> {
					if ("getText".equals(method.getName())) {
						return "found in " + browserName;
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	public static class LoginPage {
		@FindBy(id = "user")
		WebElement userField;
	}

	private final ConcurrentMap<Thread, SearchContext> browsers = new ConcurrentHashMap<>();

	@AfterMethod(alwaysRun = true)
	public void clean() {
		browsers.clear();
	}

	private SearchContext browserOfThisThread() {
		return browsers.get(Thread.currentThread());
	}

	@Test
	public void aPageBuiltOnOneThreadUsesTheBrowserOfTheThreadThatUsesIt() throws Exception {
		browsers.put(Thread.currentThread(), browserCalled("browser of the builder"));
		LoginPage page = new LoginPage();
		BasePage.initElementsForCurrentThread(page, this::browserOfThisThread);

		AtomicReference<String> seenByOtherThread = new AtomicReference<>();
		Thread other = new Thread(() -> {
			browsers.put(Thread.currentThread(), browserCalled("browser of the other thread"));
			seenByOtherThread.set(page.userField.getText());
		});
		other.start();
		other.join();

		Assert.assertEquals(seenByOtherThread.get(), "found in browser of the other thread");
		Assert.assertEquals(page.userField.getText(), "found in browser of the builder");
	}

	@Test
	public void aPageCanBeBuiltBeforeTheThreadHasABrowser() {
		LoginPage page = new LoginPage();

		BasePage.initElementsForCurrentThread(page, this::browserOfThisThread);   // no browser yet: must not look anything up

		browsers.put(Thread.currentThread(), browserCalled("browser borrowed later"));
		Assert.assertEquals(page.userField.getText(), "found in browser borrowed later");
	}

	@Test
	public void aPageKeptAcrossTestsFollowsTheBrowserTheThreadHasNow() {
		LoginPage page = new LoginPage();
		BasePage.initElementsForCurrentThread(page, this::browserOfThisThread);

		browsers.put(Thread.currentThread(), browserCalled("first test's browser"));
		Assert.assertEquals(page.userField.getText(), "found in first test's browser");

		browsers.put(Thread.currentThread(), browserCalled("next test's browser"));   // the pool handed out another one
		Assert.assertEquals(page.userField.getText(), "found in next test's browser");
	}

	@Test
	public void theLocatorIsStillTheOneInTheAnnotation() {
		LoginPage page = new LoginPage();
		List<By> asked = new java.util.ArrayList<>();
		SearchContext recording = (SearchContext) Proxy.newProxyInstance(SearchContext.class.getClassLoader(),
				new Class<?>[] { SearchContext.class }, (proxy, method, args) -> {
					if ("findElement".equals(method.getName())) {
						asked.add((By) args[0]);
						return element("recording");
					}
					throw new UnsupportedOperationException(method.getName());
				});
		BasePage.initElementsForCurrentThread(page, () -> recording);

		page.userField.getText();

		Assert.assertEquals(asked, List.of(By.id("user")));
	}
}
