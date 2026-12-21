package com.framework.config.data;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * Which URL the application config says the run goes to. The documented order is: a TestNG parameter ({@code url}, then
 * {@code baseUrl}), the {@code BASE_URL} environment variable, the {@code -Durl} / {@code -DbaseUrl} system properties, then
 * the dev / qa / prod URL of the environment. {@code BASE_URL} was read as the environment tier of <em>both</em>
 * {@code url} and {@code baseUrl}, so it beat a suite's {@code baseUrl} parameter: a CI agent that happened to have
 * {@code BASE_URL} set sent a suite that named its own URL to somewhere else.
 */
public class ProjectDirectorUrlPrecedenceTest {

	private static final String QA = "https://qa.example";

	private String savedUrl;
	private String savedBaseUrl;

	@BeforeMethod
	public void clearUrlProperties() {
		savedUrl = System.clearProperty("url");
		savedBaseUrl = System.clearProperty("baseUrl");
	}

	@AfterMethod(alwaysRun = true)
	public void restoreUrlProperties() {
		restore("url", savedUrl);
		restore("baseUrl", savedBaseUrl);
	}

	private static void restore(String key, String value) {
		if (value == null) {
			System.clearProperty(key);
		} else {
			System.setProperty(key, value);
		}
	}

	private static ConcurrentMap<String, String> params(String... keyValues) {
		ConcurrentMap<String, String> map = new ConcurrentHashMap<>();
		map.put("environment", "qa");
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put(keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	private static ProjectAppConfiguration config() {
		return (ProjectAppConfiguration) Proxy.newProxyInstance(ProjectAppConfiguration.class.getClassLoader(),
				new Class<?>[] { ProjectAppConfiguration.class }, (proxy, method, args) -> {
					switch (method.getName()) {
					case "devUrl": return "https://dev.example";
					case "qaUrl": return QA;
					case "prodUrl": return "https://prod.example";
					default: return null;
					}
				});
	}

	private static Function<String, String> environment(String baseUrl) {
		Map<String, String> variables = new ConcurrentHashMap<>();
		if (baseUrl != null) {
			variables.put("BASE_URL", baseUrl);
		}
		return variables::get;
	}

	private static String resolve(ConcurrentMap<String, String> params, String baseUrlVariable) {
		return ProjectDirector.resolveUrl(params, config(), environment(baseUrlVariable));
	}

	@Test
	public void aSuiteBaseUrlParameterBeatsTheBaseUrlVariable() {
		Assert.assertEquals(resolve(params("baseUrl", "https://suite.example"), "https://agent.example"),
				"https://suite.example");
	}

	@Test
	public void aSuiteUrlParameterBeatsTheBaseUrlParameterAndTheVariable() {
		Assert.assertEquals(resolve(params("url", "https://full.example", "baseUrl", "https://suite.example"),
				"https://agent.example"), "https://full.example");
	}

	@Test
	public void theBaseUrlVariableBeatsTheSystemPropertiesAndTheEnvironmentRoute() {
		System.setProperty("url", "https://property-url.example");
		System.setProperty("baseUrl", "https://property-base.example");

		Assert.assertEquals(resolve(params(), "https://agent.example"), "https://agent.example");
	}

	@Test
	public void theUrlPropertyComesBeforeTheBaseUrlProperty() {
		System.setProperty("url", "https://property-url.example");
		System.setProperty("baseUrl", "https://property-base.example");

		Assert.assertEquals(resolve(params(), null), "https://property-url.example");

		System.clearProperty("url");
		Assert.assertEquals(resolve(params(), null), "https://property-base.example");
	}

	@Test
	public void aBlankOrUnfilledParameterFallsThroughToTheNextSource() {
		Assert.assertEquals(resolve(params("url", "", "baseUrl", "${baseUrl}"), "https://agent.example"),
				"https://agent.example");
	}

	@Test
	public void withNoOverrideTheEnvironmentDecides() {
		Assert.assertEquals(resolve(params(), null), QA);
	}
}
