package com.framework.utils;

import java.util.ArrayList;
import java.util.List;

import com.framework.exception.FrameworkException;

/**
 * Splits delimited text (CSV, TSV, any delimiter) into records and cells, following the usual CSV quoting rules:
 * a cell that starts with {@code "} runs to the closing {@code "}, may contain the delimiter and line breaks, and holds a
 * quote as {@code ""}. A quote anywhere else in a cell is an ordinary character. Cells are not trimmed; blank lines
 * are not records.
 */
final class DelimitedText {

    private DelimitedText() {}

    /**
     * @param text      the whole file
     * @param delimiter the cell separator (may be several characters)
     * @param source    the file name, for the message when a quote is never closed
     * @return one {@code String[]} per record, header included
     * @throws FrameworkException when a quoted cell is never closed
     */
    static List<String[]> parse(String text, String delimiter, String source) {
        List<String[]> records = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        boolean cellWasQuoted = false;
        int line = 1;
        int quoteOpenedOnLine = 0;
        int length = text.length();
        int i = 0;
        while (i < length) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < length && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i += 2;
                    } else {
                        inQuotes = false;
                        i++;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    cell.append(c);
                    i++;
                }
            } else if (text.startsWith(delimiter, i)) {
                cells.add(cell.toString());
                cell.setLength(0);
                cellWasQuoted = false;
                i += delimiter.length();
            } else if (c == '\r' || c == '\n') {
                addRecord(records, cells, cell, cellWasQuoted);
                cellWasQuoted = false;
                line++;
                i += (c == '\r' && i + 1 < length && text.charAt(i + 1) == '\n') ? 2 : 1;
            } else if (c == '"' && cell.length() == 0 && !cellWasQuoted) {
                inQuotes = true;
                cellWasQuoted = true;
                quoteOpenedOnLine = line;
                i++;
            } else {
                cell.append(c);
                i++;
            }
        }
        if (inQuotes) {
            throw new FrameworkException("Data file '" + source + "' has a quoted cell that is never closed (it opens on line "
                    + quoteOpenedOnLine + "). Close the quote, or write a literal quote as \"\".");
        }
        addRecord(records, cells, cell, cellWasQuoted);
        return records;
    }

    /** Ends the current record. A line with nothing but white space is not a record; one with {@code ""} is. */
    private static void addRecord(List<String[]> records, List<String> cells, StringBuilder cell, boolean cellWasQuoted) {
        boolean blankLine = cells.isEmpty() && !cellWasQuoted && cell.toString().trim().isEmpty();
        if (!blankLine) {
            cells.add(cell.toString());
            records.add(cells.toArray(new String[0]));
        }
        cells.clear();
        cell.setLength(0);
    }
}
