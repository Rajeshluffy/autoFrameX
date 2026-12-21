package com.framework.testng;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.testng.api.base.ProjectSpecificMethods;
import com.framework.utils.TestMetadata;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Real Chrome against a small local server: {@code waitApiToLoad} waits for an API call that is in flight.
 * It used to return as soon as the page had loaded any resource at all (true of nearly every page), so a test that
 * clicked, then waited for the data, carried on while the call was still running; and on a page with no sub-resources
 * it waited the full 30 seconds for nothing.
 */
@TestMetadata(name = "WaitApiToLoadBrowserTest", authors = "framework", category = "Smoke")
public class WaitApiToLoadBrowserTest extends ProjectSpecificMethods {

	private static final long SLOW_CALL_MS = 2000;

	private static void reply(HttpExchange exchange, String type, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", type);
		exchange.sendResponseHeaders(200, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}

	private static HttpServer startServer() throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/with-script", e -> reply(e, "text/html", "<html><body><script src=\"/app.js\"></script></body></html>"));
		server.createContext("/app.js", e -> reply(e, "application/javascript", "window.appLoaded = true;"));
		server.createContext("/bare", e -> reply(e, "text/html", "<html><body><p>nothing else to load</p></body></html>"));
		server.createContext("/slow", e -> {
			try {
				Thread.sleep(SLOW_CALL_MS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
			reply(e, "text/plain", "done");
		});
		server.start();
		return server;
	}

	private static String base(HttpServer server) {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@Test
	public void waitsForACallThatIsStillRunning() throws IOException {
		HttpServer server = startServer();
		try {
			getDriver().get(base(server) + "/with-script");
			waitForPageAndApiReady();   // installs the call tracker, as every page object does after an action
			getDriver().executeScript("fetch('/slow')");   // what a click would trigger

			long start = System.nanoTime();
			waitApiToLoad();
			long waitedMs = (System.nanoTime() - start) / 1_000_000;

			Assert.assertTrue(waitedMs >= SLOW_CALL_MS - 600,
					"returned after " + waitedMs + " ms while a call that takes " + SLOW_CALL_MS + " ms was in flight");
			Assert.assertEquals(getDriver().executeScript("return window.__pendingRequests"), 0L);
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void returnsAtOnceWhenNothingIsInFlight() throws IOException {
		HttpServer server = startServer();
		try {
			getDriver().get(base(server) + "/with-script");
			waitForPageAndApiReady();

			long start = System.nanoTime();
			waitApiToLoad();
			long waitedMs = (System.nanoTime() - start) / 1_000_000;

			Assert.assertTrue(waitedMs < 1500, "nothing to wait for, yet it took " + waitedMs + " ms");
		} finally {
			server.stop(0);
		}
	}

	@Test
	public void aPageWithNoSubResourcesDoesNotWaitOutTheTimeout() throws IOException {
		HttpServer server = startServer();
		try {
			getDriver().get(base(server) + "/bare");

			long start = System.nanoTime();
			waitApiToLoad();
			long waitedMs = (System.nanoTime() - start) / 1_000_000;

			Assert.assertTrue(waitedMs < 5000, "it used to wait 30 s here; this time it took " + waitedMs + " ms");
		} finally {
			server.stop(0);
		}
	}
}
