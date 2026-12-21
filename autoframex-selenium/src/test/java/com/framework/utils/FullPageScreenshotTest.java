package com.framework.utils;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.openqa.selenium.OutputType;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * {@code captureFullPage} scrolls down in viewport-sized steps and stitches the screenshots. The browser cannot scroll past
 * (page height - viewport height), so the last strip is taken from higher up than the step asked for; it used to be drawn
 * at the step's position anyway, which repeated a band of the page and cut off the real bottom. The fake page below behaves
 * like a browser (clamped scrolling, a device pixel ratio) and is made of 100-pixel bands of distinct colours, so a wrong
 * strip position shows up as a wrong colour.
 */
public class FullPageScreenshotTest {

	private static final int BAND_CSS_PX = 100;

	private static Color bandColour(int band) {
		return new Color(10 + (band * 9) % 220, 240 - (band * 7) % 200, 30 + (band * 53) % 200);
	}

	/** A page of {@code pageCssHeight} CSS pixels, drawn at {@code ratio} screenshot pixels per CSS pixel. */
	private static final class FakeBrowser extends RemoteWebDriver {
		private final BufferedImage page;
		private final int viewportCss;
		private final int pageCss;
		private final double ratio;
		private long scrollY;

		FakeBrowser(int pageCssHeight, int viewportCssHeight, double ratio) {
			this.pageCss = pageCssHeight;
			this.viewportCss = viewportCssHeight;
			this.ratio = ratio;
			int width = (int) Math.round(300 * ratio);
			page = new BufferedImage(width, (int) Math.round(pageCssHeight * ratio), BufferedImage.TYPE_INT_RGB);
			Graphics2D g = page.createGraphics();
			for (int band = 0; band * BAND_CSS_PX < pageCssHeight; band++) {
				g.setColor(bandColour(band));
				g.fillRect(0, (int) Math.round(band * BAND_CSS_PX * ratio), width,
						(int) Math.round(BAND_CSS_PX * ratio));
			}
			g.dispose();
		}

		@Override
		public Object executeScript(String script, Object... args) {
			if (script.startsWith("window.scrollTo(0, ")) {
				long requested = Long.parseLong(script.substring("window.scrollTo(0, ".length(), script.length() - 1));
				scrollY = Math.max(0, Math.min(requested, pageCss - viewportCss));   // what a browser does
				return null;
			}
			if (script.contains("scrollY")) {
				return scrollY;
			}
			if (script.contains("scrollHeight")) {
				return (long) pageCss;
			}
			if (script.contains("innerHeight")) {
				return (long) viewportCss;
			}
			if (script.contains("devicePixelRatio")) {
				return ratio;
			}
			throw new IllegalArgumentException("unexpected script: " + script);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <X> X getScreenshotAs(OutputType<X> target) {
			try {
				int top = (int) Math.round(scrollY * ratio);
				int height = (int) Math.round(viewportCss * ratio);
				BufferedImage view = page.getSubimage(0, top, page.getWidth(), height);
				File file = File.createTempFile("fake-strip", ".png");
				file.deleteOnExit();
				ImageIO.write(view, "png", file);
				return (X) file;
			} catch (IOException e) {
				throw new IllegalStateException(e);
			}
		}
	}

	private static void assertEveryBandHasItsColour(BufferedImage image, int pageCssHeight, double ratio) {
		for (int band = 0; band * BAND_CSS_PX < pageCssHeight; band++) {
			int y = (int) Math.round((band * BAND_CSS_PX + BAND_CSS_PX / 2.0) * ratio);
			Color actual = new Color(image.getRGB(image.getWidth() / 2, y));
			Color expected = bandColour(band);
			int distance = Math.abs(actual.getRed() - expected.getRed()) + Math.abs(actual.getGreen() - expected.getGreen())
					+ Math.abs(actual.getBlue() - expected.getBlue());
			Assert.assertTrue(distance < 40, "band " + band + " should be " + expected + " but is " + actual);
		}
	}

	private static BufferedImage capture(FakeBrowser browser) throws IOException {
		Path dir = Files.createTempDirectory("full-page");
		String path = ScreenshotUtils.captureFullPage(browser, dir.toString());
		Assert.assertNotNull(path, "a full-page screenshot should have been saved");
		return ImageIO.read(new File(path));
	}

	@Test
	public void aPageThatIsNotAMultipleOfTheViewportKeepsItsRealBottom() throws IOException {
		// 2500 px page, 1000 px viewport: strips at 0, 1000 and a clamped 1500 (not the 2000 that was asked for)
		BufferedImage image = capture(new FakeBrowser(2500, 1000, 1.0));

		Assert.assertEquals(image.getHeight(), 2500);
		assertEveryBandHasItsColour(image, 2500, 1.0);
	}

	@Test
	public void aHighDpiScreenIsStitchedAtItsOwnScale() throws IOException {
		BufferedImage image = capture(new FakeBrowser(2500, 1000, 2.0));

		Assert.assertEquals(image.getHeight(), 5000);
		assertEveryBandHasItsColour(image, 2500, 2.0);
	}

	@Test
	public void aPageThatIsAMultipleOfTheViewportIsStillRight() throws IOException {
		BufferedImage image = capture(new FakeBrowser(3000, 1000, 1.0));

		Assert.assertEquals(image.getHeight(), 3000);
		assertEveryBandHasItsColour(image, 3000, 1.0);
	}

	@Test
	public void aPageJustTallerThanTheViewportIsRight() throws IOException {
		BufferedImage image = capture(new FakeBrowser(1100, 1000, 1.0));

		Assert.assertEquals(image.getHeight(), 1100);
		assertEveryBandHasItsColour(image, 1100, 1.0);
	}
}
