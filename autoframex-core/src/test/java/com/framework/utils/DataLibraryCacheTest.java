package com.framework.utils;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * What {@code DataLibrary} caches, and under which key. The key was the file name alone, so the same name under another
 * {@code -DdataDir} came back with the first folder's rows; {@code users} and {@code ./users} were two entries; the cached
 * arrays were handed out as they were, so a test that changed a row changed it for every later reader; and
 * {@code readExcelAsAccount} could not take an absolute path (it put the working folder in front of it).
 */
public class DataLibraryCacheTest {

	private Path first;
	private Path second;
	private String savedDataDir;

	@BeforeMethod
	public void twoDataFolders() throws IOException {
		if (System.getenv("DATA_DIR") != null && !System.getenv("DATA_DIR").isBlank()) {
			throw new SkipException("DATA_DIR is set in this process and wins over -DdataDir");
		}
		first = Files.createTempDirectory("datalibrary-first");
		second = Files.createTempDirectory("datalibrary-second");
		savedDataDir = System.getProperty("dataDir");
	}

	@AfterMethod(alwaysRun = true)
	public void restore() throws IOException {
		if (savedDataDir == null) {
			System.clearProperty("dataDir");
		} else {
			System.setProperty("dataDir", savedDataDir);
		}
		for (Path dir : new Path[] { first, second }) {
			if (dir != null) {
				try (var files = Files.list(dir)) {
					files.forEach(f -> f.toFile().delete());
				}
				Files.deleteIfExists(dir);
			}
		}
	}

	private static String uniqueName() {
		return "cache_" + System.nanoTime();
	}

	@Test
	public void theSameNameInAnotherDataFolderIsAnotherFile() throws IOException {
		String name = uniqueName();
		Files.writeString(first.resolve(name + ".csv"), "id\nfrom-first\n");
		Files.writeString(second.resolve(name + ".csv"), "id\nfrom-second\n");

		System.setProperty("dataDir", first.toString());
		Assert.assertEquals(DataLibrary.readCsvData(name)[0][0], "from-first");
		System.setProperty("dataDir", second.toString());

		Assert.assertEquals(DataLibrary.readCsvData(name)[0][0], "from-second",
				"the rows of the first folder were served for the second");
	}

	@Test
	public void twoSpellingsOfOnePathShareOneCacheEntry() throws IOException {
		String name = uniqueName();
		Path file = first.resolve(name + ".csv");
		Files.writeString(file, "id\noriginal\n");
		System.setProperty("dataDir", first.toString());
		Assert.assertEquals(DataLibrary.readCsvData(name)[0][0], "original");

		Files.writeString(file, "id\nchanged-on-disk\n");

		Assert.assertEquals(DataLibrary.readCsvData("./" + name)[0][0], "original",
				"'./name' is the same file as 'name': one cache entry, so it is read once");
	}

	@Test
	public void changingTheRowsYouGotDoesNotChangeWhatTheNextReaderGets() throws IOException {
		String name = uniqueName();
		Files.writeString(first.resolve(name + ".csv"), "id,name\n1,alice\n2,bob\n");
		System.setProperty("dataDir", first.toString());

		Object[][] mine = DataLibrary.readCsvData(name);
		mine[0][1] = "changed by a test";
		mine[1] = new Object[] { "x", "y" };

		Object[][] next = DataLibrary.readCsvData(name);
		Assert.assertEquals(next[0][1], "alice");
		Assert.assertEquals(next[1][1], "bob");
	}

	@Test
	public void theSameGoesForExcelRows() throws IOException {
		String name = uniqueName();
		writeWorkbook(first.resolve(name + ".xlsx"), new String[][] { { "id", "name" }, { "1", "alice" } });
		System.setProperty("dataDir", first.toString());

		DataLibrary.readExcelData(name)[0][1] = "changed by a test";

		Assert.assertEquals(DataLibrary.readExcelData(name)[0][1], "alice");
	}

	@Test
	public void anAbsolutePathToAnAccountFileIsUsedAsGiven() throws IOException {
		Path file = first.resolve("accounts.xlsx");
		writeWorkbook(file, new String[][] {
				{ "companyUser", "companyPass", "user", "userPass" },
				{ "acme", "cp1", "alice", "up1" } });

		List<Object[]> accounts = DataLibrary.readExcelAsAccount(file.toAbsolutePath().toString());

		Assert.assertEquals(accounts.size(), 1);
		Assert.assertEquals(accounts.get(0)[0], "acme");
	}

	private static void writeWorkbook(Path file, String[][] rows) throws IOException {
		try (XSSFWorkbook wb = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(file)) {
			XSSFSheet sheet = wb.createSheet("data");
			for (int r = 0; r < rows.length; r++) {
				XSSFRow row = sheet.createRow(r);
				for (int c = 0; c < rows[r].length; c++) {
					row.createCell(c).setCellValue(rows[r][c]);
				}
			}
			wb.write(out);
		}
	}
}
