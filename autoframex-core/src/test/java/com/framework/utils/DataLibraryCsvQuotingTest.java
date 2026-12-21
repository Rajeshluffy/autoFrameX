package com.framework.utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import com.framework.exception.FrameworkException;

/**
 * A CSV cell may be quoted so that it can hold the delimiter: {@code "Smith, John",x} is two cells. The reader split every
 * line on every comma and kept the quotes, so such a row came out with three columns, the data shifted, and every test that
 * used the later columns got the wrong value without any error.
 */
public class DataLibraryCsvQuotingTest {

	private Path dir;
	private String savedDataDir;

	@BeforeMethod
	public void useATemporaryDataFolder() throws IOException {
		dir = Files.createTempDirectory("datalibrary-csv");
		savedDataDir = System.getProperty("dataDir");
		System.setProperty("dataDir", dir.toString());
	}

	@AfterMethod(alwaysRun = true)
	public void restore() throws IOException {
		if (savedDataDir == null) {
			System.clearProperty("dataDir");
		} else {
			System.setProperty("dataDir", savedDataDir);
		}
		try (var files = Files.list(dir)) {
			files.forEach(f -> f.toFile().delete());
		}
		Files.deleteIfExists(dir);
	}

	private Object[][] readCsv(String content) throws IOException {
		String name = "quoting_" + System.nanoTime();
		Files.writeString(dir.resolve(name + ".csv"), content, StandardCharsets.UTF_8);
		return DataLibrary.readCsvData(name);
	}

	private static List<String> row(Object[][] data, int index) {
		return Arrays.asList(Arrays.copyOf(data[index], data[index].length, String[].class));
	}

	// ------------------------------------------------------------------ through DataLibrary

	@Test
	public void aQuotedCellCanHoldTheDelimiter() throws IOException {
		Object[][] data = readCsv("name,city,age\n\"Smith, John\",Paris,41\n");

		Assert.assertEquals(row(data, 0), List.of("Smith, John", "Paris", "41"));
	}

	@Test
	public void aDoubledQuoteInsideAQuotedCellIsOneQuote() throws IOException {
		Object[][] data = readCsv("a,b\n\"He said \"\"hi\"\"\",x\n");

		Assert.assertEquals(row(data, 0), List.of("He said \"hi\"", "x"));
	}

	@Test
	public void aQuotedCellCanSpanLines() throws IOException {
		Object[][] data = readCsv("a,b\n\"line one\nline two\",x\nnext,y\n");

		Assert.assertEquals(data.length, 2);
		Assert.assertEquals(row(data, 0), List.of("line one\nline two", "x"));
		Assert.assertEquals(row(data, 1), List.of("next", "y"));
	}

	@Test
	public void plainFilesReadAsTheyAlwaysDid() throws IOException {
		Object[][] data = readCsv("user,pass,role\r\nalice,s3,admin\r\n\r\n   \r\nbob,,viewer,\r\n");

		Assert.assertEquals(data.length, 2, "the header and the blank lines are not rows");
		Assert.assertEquals(row(data, 0), List.of("alice", "s3", "admin"));
		Assert.assertEquals(row(data, 1), List.of("bob", "", "viewer", ""), "empty cells and a trailing delimiter are kept");
	}

	@Test
	public void cellsAreNotTrimmedAndAQuoteInsideAnUnquotedCellIsLiteral() throws IOException {
		Object[][] data = readCsv("a,b\n  padded ,5\" pipe\n");

		Assert.assertEquals(row(data, 0), List.of("  padded ", "5\" pipe"));
	}

	@Test
	public void aQuotedEmptyCellIsAnEmptyCellNotABlankLine() throws IOException {
		Object[][] data = readCsv("a\n\"\"\n");

		Assert.assertEquals(data.length, 1);
		Assert.assertEquals(row(data, 0), List.of(""));
	}

	@Test
	public void aQuoteThatIsNeverClosedFailsAndNamesTheLine() {
		FrameworkException e = Assert.expectThrows(FrameworkException.class,
				() -> readCsv("a,b\nok,fine\n\"never closed,x\nlast,row\n"));

		Assert.assertTrue(e.getMessage().contains("line 3"), e.getMessage());
	}

	// ------------------------------------------------------------------ the parser

	@Test
	public void aDelimiterOfSeveralCharactersAndTabsWork() {
		Assert.assertEquals(Arrays.asList(DelimitedText.parse("h\n\"a||b\"||c\n", "||", "x").get(1)), List.of("a||b", "c"));
		Assert.assertEquals(Arrays.asList(DelimitedText.parse("h\n\"a\tb\"\tc\n", "\t", "x").get(1)), List.of("a\tb", "c"));
	}

	@Test
	public void aTextWithNoRecordsParsesToNothing() {
		Assert.assertTrue(DelimitedText.parse("", ",", "x").isEmpty());
		Assert.assertTrue(DelimitedText.parse("\n\n", ",", "x").isEmpty());
	}
}
