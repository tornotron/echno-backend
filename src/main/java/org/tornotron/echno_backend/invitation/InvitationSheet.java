package org.tornotron.echno_backend.invitation;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.dhatim.fastexcel.reader.Cell;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;
import org.springframework.lang.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Reads the people of a bulk invitation from an uploaded .xlsx or .csv, and writes the empty template.
 *
 * <p>The columns are {@code Name}, {@code Email}, {@code Designation} and {@code Phone}; only Name and
 * Email must be present. They may come in any order, under a title block (the first 20 rows are
 * searched for the header), and a few common synonyms are accepted (Full name, Email address, Job
 * title, Mobile). This class reads cells as text and nothing more: whether a row may be invited is
 * {@link BulkInvitationService}'s question.
 *
 * <p>An .xlsx is a zip, so a small upload can unpack to gigabytes. Before the workbook reader sees it,
 * every entry is inflated here with a running count, and the upload is refused past
 * {@link #MAX_UNPACKED_BYTES} or {@link #MAX_ENTRIES}. The reader is then given the entries as counted,
 * repacked, so it cannot read anything the count did not see (a zip's local headers and its central
 * directory can disagree). Rows are streamed, at most {@link #MAX_SCANNED_ROWS} are looked at, and a
 * sheet with more than {@link #MAX_ROWS} people is refused whole.
 */
final class InvitationSheet {

    /** The most people one upload may invite. */
    static final int MAX_ROWS = 500;
    /** The largest upload read. A 500-row sheet is a few tens of kilobytes. */
    static final long MAX_FILE_BYTES = 2L * 1024 * 1024;
    /** The most an .xlsx may unpack to, all entries together. */
    static final long MAX_UNPACKED_BYTES = 20L * 1024 * 1024;
    /** The most entries an .xlsx may hold. Excel writes about a dozen. */
    static final int MAX_ENTRIES = 200;
    /** Rows looked at in all, blank ones included, before a sheet is called too large. */
    static final int MAX_SCANNED_ROWS = 10_000;
    /** Sheets of a workbook searched for the header. */
    private static final int MAX_SHEETS = 10;
    /** Cells of a row read. The columns sit in the first few; a sheet can declare 16,384. */
    private static final int MAX_COLUMNS = 100;
    private static final int HEADER_SEARCH_ROWS = 20;
    private static final String NOT_A_WORKBOOK = "The file could not be read as an Excel workbook (.xlsx). "
            + "Save it from Excel as .xlsx and try again.";

    /** The template's header, in order. */
    static final List<String> TEMPLATE_HEADERS = List.of("Name", "Email", "Designation", "Phone");

    enum Column { NAME, EMAIL, DESIGNATION, PHONE }

    /** One person as read, cells trimmed and blank cells null. {@code rowNumber} is the sheet's own, from 1. */
    record Line(int rowNumber, @Nullable String name, @Nullable String email, @Nullable String designation,
                @Nullable String phone) {
    }

    /** The people of the sheet, or why the file could not be read at all. */
    record Result(@Nullable String sheetName, List<Line> lines, List<String> fileErrors) {

        static Result refused(String reason) {
            return new Result(null, List.of(), List.of(reason));
        }
    }

    /** One row as text, before the columns are known. */
    private record Raw(int number, List<String> cells) {
    }

    /** The file is not something this class reads. */
    private static final class Unreadable extends RuntimeException {
        Unreadable(String message) {
            super(message, null, false, false);
        }
    }

    private InvitationSheet() {
    }

    // --- Reading ---------------------------------------------------------------------------------

    static Result read(byte[] bytes, @Nullable String filename) {
        if (bytes.length > MAX_FILE_BYTES) {
            return Result.refused("The file is larger than 2 MB. A list of 500 people is far smaller; "
                    + "remove other sheets or images and try again.");
        }
        try {
            if (isZip(bytes)) {
                return readWorkbook(repacked(bytes));
            }
            if (isCsvName(filename) || looksLikeText(bytes)) {
                return readCsv(bytes);
            }
            return Result.refused("The file is not an Excel workbook (.xlsx) or a CSV file. "
                    + "Save it from Excel as .xlsx and try again.");
        } catch (Unreadable e) {
            return Result.refused(e.getMessage());
        }
    }

    private static Result readWorkbook(byte[] bytes) {
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(bytes))) {
            List<Sheet> sheets = workbook.getSheets().limit(MAX_SHEETS).toList();
            for (Sheet sheet : sheets) {
                try (Stream<Row> stream = sheet.openStream()) {
                    Iterator<Raw> rows = stream.map(InvitationSheet::raw).iterator();
                    Result result = lines(sheet.getName(), rows);
                    if (result != null) {
                        return result;
                    }
                }
            }
            return Result.refused(noHeader());
        } catch (IOException | RuntimeException e) {
            return Result.refused(NOT_A_WORKBOOK);
        }
    }

    private static Result readCsv(byte[] bytes) {
        Result result = lines(null, new CsvRows(text(bytes)));
        return result != null ? result : Result.refused(noHeader());
    }

    /** Null when the rows hold no header in their first rows, so the next sheet can be tried. */
    @Nullable
    private static Result lines(@Nullable String sheetName, Iterator<Raw> rows) {
        Map<Column, Integer> columns = null;
        int scanned = 0;
        while (columns == null && scanned < HEADER_SEARCH_ROWS && rows.hasNext()) {
            columns = header(rows.next());
            scanned++;
        }
        if (columns == null) {
            return null;
        }
        List<Line> out = new ArrayList<>();
        while (rows.hasNext()) {
            if (++scanned > MAX_SCANNED_ROWS) {
                return new Result(sheetName, List.of(), List.of("The sheet has more than " + MAX_SCANNED_ROWS
                        + " rows. Keep only the people to invite, " + MAX_ROWS + " at most, and try again."));
            }
            Line line = line(rows.next(), columns);
            if (line == null) {
                continue;
            }
            if (out.size() == MAX_ROWS) {
                return new Result(sheetName, List.of(), List.of("The sheet lists more than " + MAX_ROWS
                        + " people. Split it into files of " + MAX_ROWS + " or fewer."));
            }
            out.add(line);
        }
        if (out.isEmpty()) {
            return new Result(sheetName, List.of(), List.of("The sheet has a header row but nobody listed under it."));
        }
        return new Result(sheetName, out, List.of());
    }

    @Nullable
    private static Map<Column, Integer> header(Raw row) {
        Map<Column, Integer> found = new EnumMap<>(Column.class);
        for (int i = 0; i < row.cells().size(); i++) {
            Column column = columnFor(normalise(row.cells().get(i)));
            if (column != null) {
                found.putIfAbsent(column, i);
            }
        }
        return found.containsKey(Column.NAME) && found.containsKey(Column.EMAIL) ? found : null;
    }

    @Nullable
    private static Column columnFor(@Nullable String name) {
        if (name == null) {
            return null;
        }
        return switch (name) {
            case "name", "fullname", "employeename", "personname" -> Column.NAME;
            case "email", "emailaddress", "emailid", "mail", "workemail" -> Column.EMAIL;
            case "designation", "jobtitle", "title", "position" -> Column.DESIGNATION;
            case "phone", "phonenumber", "phoneno", "mobile", "mobilenumber", "mobileno", "contactnumber",
                 "contactno" -> Column.PHONE;
            default -> null;
        };
    }

    /** Null for a row with nothing in any of the columns. */
    @Nullable
    private static Line line(Raw row, Map<Column, Integer> columns) {
        String name = cell(row, columns.get(Column.NAME));
        String email = cell(row, columns.get(Column.EMAIL));
        String designation = cell(row, columns.get(Column.DESIGNATION));
        String phone = cell(row, columns.get(Column.PHONE));
        if (name == null && email == null && designation == null && phone == null) {
            return null;
        }
        return new Line(row.number(), name, email, designation, phone);
    }

    @Nullable
    private static String cell(Raw row, @Nullable Integer index) {
        if (index == null || index >= row.cells().size()) {
            return null;
        }
        return row.cells().get(index);
    }

    private static Raw raw(Row row) {
        int count = Math.min(row.getCellCount(), MAX_COLUMNS);
        List<String> cells = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            cells.add(text(row.getCell(i)));
        }
        return new Raw(row.getRowNum(), cells);
    }

    /** The cell as trimmed text, a number without trailing zeros or an exponent; null when empty. */
    @Nullable
    private static String text(@Nullable Cell cell) {
        if (cell == null) {
            return null;
        }
        String value = switch (cell.getType()) {
            case EMPTY, ERROR -> null;
            case NUMBER -> cell.asNumber().stripTrailingZeros().toPlainString();
            case STRING -> cell.getText();
            default -> cell.getRawValue();
        };
        return blankToNull(value);
    }

    @Nullable
    static String blankToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Nullable
    private static String normalise(@Nullable String header) {
        if (header == null) {
            return null;
        }
        String n = header.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", "").replaceAll("[^a-z0-9]", "");
        return n.isEmpty() ? null : n;
    }

    private static String noHeader() {
        return "No sheet has a header row with a \"Name\" and an \"Email\" column in its first "
                + HEADER_SEARCH_ROWS + " rows. Download the template and fill it in.";
    }

    // --- Zip guard -------------------------------------------------------------------------------

    private static boolean isZip(byte[] bytes) {
        return bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
    }

    /**
     * The workbook's entries, inflated under the caps and packed again. Refuses a workbook that unpacks
     * past the caps, so the reader never starts on one. Entries are found through the central directory,
     * as the workbook reader finds them, so an entry written with a trailing data descriptor (common in
     * streaming writers) is read too.
     */
    static byte[] repacked(byte[] bytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length * 4);
        long unpacked = 0;
        int entries = 0;
        byte[] buffer = new byte[16 * 1024];
        try (ZipFile in = ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(bytes)).get();
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(Deflater.BEST_SPEED);
            Enumeration<ZipArchiveEntry> all = in.getEntriesInPhysicalOrder();
            while (all.hasMoreElements()) {
                ZipArchiveEntry entry = all.nextElement();
                if (++entries > MAX_ENTRIES) {
                    throw new Unreadable("The workbook holds more parts than a sheet of people needs, so it was not read.");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                zip.putNextEntry(new ZipEntry(entry.getName()));
                try (InputStream data = in.getInputStream(entry)) {
                    int n;
                    while ((n = data.read(buffer)) > 0) {
                        unpacked += n;
                        if (unpacked > MAX_UNPACKED_BYTES) {
                            throw new Unreadable("The workbook unpacks to more than "
                                    + (MAX_UNPACKED_BYTES / (1024 * 1024)) + " MB, far more than a list of "
                                    + MAX_ROWS + " people, so it was not read.");
                        }
                        zip.write(buffer, 0, n);
                    }
                }
                zip.closeEntry();
            }
        } catch (Unreadable refused) {
            throw refused;
        } catch (IOException | RuntimeException e) {
            throw new Unreadable(NOT_A_WORKBOOK);
        }
        if (entries == 0) {
            throw new Unreadable(NOT_A_WORKBOOK);
        }
        return out.toByteArray();
    }

    // --- CSV -------------------------------------------------------------------------------------

    private static boolean isCsvName(@Nullable String filename) {
        return filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".csv");
    }

    /** No NUL byte in the first kilobyte: a text file, not some other binary. */
    private static boolean looksLikeText(byte[] bytes) {
        for (int i = 0; i < Math.min(bytes.length, 1024); i++) {
            if (bytes[i] == 0) {
                return false;
            }
        }
        return true;
    }

    /** UTF-8 (Excel's "CSV UTF-8"), else Windows-1252 (Excel's plain "CSV"). A byte order mark is dropped. */
    private static String text(byte[] bytes) {
        String decoded;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException notUtf8) {
            decoded = new String(bytes, Charset.forName("windows-1252"));
        }
        return decoded.startsWith("\uFEFF") ? decoded.substring(1) : decoded;
    }

    /**
     * RFC 4180 records: quoted fields may hold the separator, a doubled quote and line breaks. The
     * separator is a comma, or a semicolon when the first line has semicolons and no comma, as Excel
     * writes in locales that use the comma for decimals.
     */
    private static final class CsvRows implements Iterator<Raw> {
        private final String text;
        private final char separator;
        private int at;
        private int record;

        CsvRows(String text) {
            this.text = text;
            int end = text.indexOf('\n');
            String first = end < 0 ? text : text.substring(0, end);
            this.separator = first.indexOf(';') >= 0 && first.indexOf(',') < 0 ? ';' : ',';
        }

        @Override
        public boolean hasNext() {
            return at < text.length();
        }

        @Override
        public Raw next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            List<String> cells = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false;
            while (at < text.length()) {
                char c = text.charAt(at++);
                if (quoted) {
                    if (c == '"') {
                        if (at < text.length() && text.charAt(at) == '"') {
                            field.append('"');
                            at++;
                        } else {
                            quoted = false;
                        }
                    } else {
                        field.append(c);
                    }
                } else if (c == '"') {
                    quoted = true;
                } else if (c == separator) {
                    add(cells, field);
                } else if (c == '\n' || c == '\r') {
                    if (c == '\r' && at < text.length() && text.charAt(at) == '\n') {
                        at++;
                    }
                    break;
                } else {
                    field.append(c);
                }
            }
            add(cells, field);
            return new Raw(++record, cells);
        }

        private static void add(List<String> cells, StringBuilder field) {
            if (cells.size() < MAX_COLUMNS) {
                cells.add(blankToNull(field.toString()));
            }
            field.setLength(0);
        }
    }

    // --- Template --------------------------------------------------------------------------------

    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String DOCUMENT_RELATIONSHIPS =
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    /**
     * The empty template: one sheet, the header row in bold and frozen, and the Phone column formatted
     * as text so Excel keeps a leading + or 0.
     */
    static byte[] template() {
        StringBuilder header = new StringBuilder();
        for (int i = 0; i < TEMPLATE_HEADERS.size(); i++) {
            header.append("<c r=\"").append((char) ('A' + i)).append("1\" t=\"inlineStr\" s=\"1\"><is><t>")
                    .append(TEMPLATE_HEADERS.get(i)).append("</t></is></c>");
        }
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("[Content_Types].xml", XML_HEAD
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>");
        parts.put("_rels/.rels", XML_HEAD
                + "<Relationships xmlns=\"" + RELATIONSHIPS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + DOCUMENT_RELATIONSHIPS + "/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>");
        parts.put("xl/workbook.xml", XML_HEAD
                + "<workbook xmlns=\"" + MAIN + "\" xmlns:r=\"" + DOCUMENT_RELATIONSHIPS + "\">"
                + "<sheets><sheet name=\"Employees\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "</workbook>");
        parts.put("xl/_rels/workbook.xml.rels", XML_HEAD
                + "<Relationships xmlns=\"" + RELATIONSHIPS + "\">"
                + "<Relationship Id=\"rId1\" Type=\"" + DOCUMENT_RELATIONSHIPS + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"" + DOCUMENT_RELATIONSHIPS + "/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>");
        parts.put("xl/styles.xml", XML_HEAD
                + "<styleSheet xmlns=\"" + MAIN + "\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
                + "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"3\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
                + "<xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>");
        parts.put("xl/worksheets/sheet1.xml", XML_HEAD
                + "<worksheet xmlns=\"" + MAIN + "\">"
                + "<sheetViews><sheetView workbookViewId=\"0\">"
                + "<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>"
                + "</sheetView></sheetViews>"
                + "<cols><col min=\"1\" max=\"1\" width=\"28\" customWidth=\"1\"/>"
                + "<col min=\"2\" max=\"2\" width=\"34\" customWidth=\"1\"/>"
                + "<col min=\"3\" max=\"3\" width=\"24\" customWidth=\"1\"/>"
                + "<col min=\"4\" max=\"4\" width=\"20\" style=\"2\" customWidth=\"1\"/></cols>"
                + "<sheetData><row r=\"1\">" + header + "</row></sheetData>"
                + "</worksheet>");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** For tests: reads a template or any workbook given as a stream. */
    static Result read(InputStream in, @Nullable String filename) throws IOException {
        return read(in.readNBytes((int) MAX_FILE_BYTES + 1), filename);
    }
}
