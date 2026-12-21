package com.framework.testng;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.testng.api.base.ProjectSpecificMethods;
import com.framework.utils.TestMetadata;
import com.sun.net.httpserver.HttpServer;

/**
 * Real Chrome: a file the page downloads lands in the folder {@code getDownloadDirectory()} names for this browser.
 */
@TestMetadata(name = "DownloadFolderBrowserTest", authors = "framework", category = "Smoke")
public class DownloadFolderBrowserTest extends ProjectSpecificMethods {

	private static HttpServer startServer() throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/report.csv", e -> {
			byte[] body = "id,name\n1,first\n".getBytes(StandardCharsets.UTF_8);
			e.getResponseHeaders().add("Content-Type", "application/octet-stream");
			e.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"report.csv\"");
			e.sendResponseHeaders(200, body.length);
			try (OutputStream out = e.getResponseBody()) {
				out.write(body);
			}
		});
		server.start();
		return server;
	}

	@Test
	public void aDownloadLandsInTheFolderThisBrowserWasGiven() throws Exception {
		HttpServer server = startServer();
		try {
			Path folder = getDownloadDirectory();
			Assert.assertTrue(Files.isDirectory(folder), folder + " should exist");

			getDriver().get("http://127.0.0.1:" + server.getAddress().getPort() + "/report.csv");

			Path file = folder.resolve("report.csv");
			long deadline = System.currentTimeMillis() + 20_000;
			while (!Files.exists(file) && System.currentTimeMillis() < deadline) {
				Thread.sleep(200);
			}
			Assert.assertTrue(Files.exists(file), "report.csv was not downloaded into " + folder);
			Assert.assertEquals(Files.readString(file), "id,name\n1,first\n");
		} finally {
			server.stop(0);
		}
	}
}
