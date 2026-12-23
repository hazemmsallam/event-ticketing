package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Single-sheet XLSX exchange for external ticket identifiers. Never evaluates formulas. */
public final class TicketWorkbook {
    private TicketWorkbook() {}
    public record Row(int rowNumber, String seatLabel, String ticketNumber, String barcode) {}

    private static final int MAX_ROWS = 10_000;
    private static final int MAX_FILE = 3 * 1024 * 1024;
    private static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String RELATIONS = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">";
    private static final String HEADERS = "Expected SeatLabel, TicketNumber and optional Barcode in row 1.";

    public static byte[] template(List<String> labels) {
        if (labels.size() > MAX_ROWS) throw invalid("Maximum 10000 seats per workbook.");
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            put(zip, "[Content_Types].xml", """
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                      <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                    </Types>""");
            put(zip, "_rels/.rels", RELATIONS + relation(1, "officeDocument", "xl/workbook.xml") + "</Relationships>");
            put(zip, "xl/_rels/workbook.xml.rels", RELATIONS + relation(1, "worksheet", "worksheets/sheet1.xml")
                    + relation(2, "styles", "styles.xml") + "</Relationships>");
            put(zip, "xl/workbook.xml", """
                    <workbook xmlns="%s" xmlns:r="%s"><sheets>
                      <sheet name="Tickets" sheetId="1" r:id="rId1"/>
                    </sheets></workbook>""".formatted(MAIN, REL));
            put(zip, "xl/styles.xml", """
                    <styleSheet xmlns="%s">
                      <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
                      <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
                      <borders count="1"><border/></borders>
                      <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                      <cellXfs count="2"><xf numFmtId="0" xfId="0"/><xf numFmtId="49" applyNumberFormat="1" xfId="0"/></cellXfs>
                      <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
                    </styleSheet>""".formatted(MAIN));
            var sheet = new StringBuilder("""
                    <worksheet xmlns="%s"><cols><col min="1" max="3" width="32" customWidth="1" style="1"/></cols>
                    <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>SeatLabel</t></is></c>
                    <c r="B1" t="inlineStr"><is><t>TicketNumber</t></is></c>
                    <c r="C1" t="inlineStr"><is><t>Barcode</t></is></c></row>""".formatted(MAIN));
            int i = 1;
            for (String label : labels) {
                i++;
                String escaped = label.replaceAll("_(?=x[0-9a-fA-F]{4}_)", "_x005F_")
                        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
                sheet.append("<row r=\"").append(i).append("\"><c r=\"A").append(i)
                        .append("\" s=\"1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(escaped)
                        .append("</t></is></c><c r=\"B").append(i).append("\" s=\"1\"/><c r=\"C")
                        .append(i).append("\" s=\"1\"/></row>");
            }
            put(zip, "xl/worksheets/sheet1.xml", sheet.append("</sheetData></worksheet>").toString());
        } catch (IOException ex) {
            throw invalid("Cannot create ticket template.");
        }
        return out.toByteArray();
    }

    private static String relation(int id, String type, String target) {
        return "<Relationship Id=\"rId" + id + "\" Type=\"" + REL + "/" + type + "\" Target=\"" + target + "\"/>";
    }

    private static void put(ZipOutputStream zip, String name, String value) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    public static List<Row> read(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_FILE) throw invalid("Upload one XLSX file up to 3 MB.");
        try {
            var parts = unpack(bytes);
            var parser = new Parser();
            String sheet = parser.worksheet(parts);
            parser.loadStyles(parts.get("xl/styles.xml"));
            parser.loadStrings(parts.get("xl/sharedStrings.xml"));
            return parser.rows(parts.get(sheet));
        } catch (IOException | XMLStreamException | IllegalArgumentException ex) {
            throw invalid("Invalid XLSX file. Use the supplied template.");
        }
    }

    private static Map<String, byte[]> unpack(byte[] bytes) throws IOException {
        var parts = new HashMap<String, byte[]>();
        var seen = new HashSet<String>();
        int remaining = 16 * 1024 * 1024;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                String name = entry.getName();
                if (seen.size() >= 128 || !seen.add(name) || name.length() > 256 || name.contains("..")
                        || name.contains("\\") || name.startsWith("/") || name.endsWith(".bin")) {
                    throw invalid("Unsupported XLSX archive structure.");
                }
                byte[] data = zip.readNBytes(remaining + 1);
                remaining -= data.length;
                if (remaining < 0) throw invalid("Uncompressed XLSX exceeds 16 MB.");
                if (!entry.isDirectory()) parts.put(name, data);
            }
        }
        return parts;
    }

    private static BusinessRuleException invalid(String message) {
        return new BusinessRuleException(message);
    }

    private static final class Parser {
        private final XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        private final List<String> strings = new ArrayList<>();
        private final List<String> formats = new ArrayList<>();
        private final Deque<String> path = new ArrayDeque<>();
        private XMLStreamReader xml;
        private int nodes;

        Parser() {
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            factory.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
        }

        private String attr(String key) {
            return xml.getAttributeValue(null, key);
        }

        private void open(byte[] data, String root) throws XMLStreamException {
            if (data == null) throw invalid("Missing XLSX component: " + root + ".");
            xml = factory.createXMLStreamReader(new ByteArrayInputStream(data));
            path.clear();
            if (!next().equals(root) || (!root.equals("Relationships") && !MAIN.equals(xml.getNamespaceURI()))) {
                throw invalid("Invalid XLSX component: " + root + ".");
            }
        }

        // Return element names, slash-prefixed end tags, text (#) or end of document.
        private String next() throws XMLStreamException {
            while (xml.hasNext()) {
                switch (xml.next()) {
                    case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE ->
                            throw invalid("XML entities and DTDs are not supported.");
                    case XMLStreamConstants.START_ELEMENT -> {
                        if (++nodes > 400_000 || path.size() >= 32 || xml.getAttributeCount() > 64) {
                            throw invalid("XLSX structure is too complex.");
                        }
                        path.push(xml.getLocalName());
                        return path.peek();
                    }
                    case XMLStreamConstants.END_ELEMENT -> { return "/" + path.pop(); }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> { return "#"; }
                }
            }
            xml.close();
            return "";
        }

        String worksheet(Map<String, byte[]> parts) throws XMLStreamException {
            open(parts.get("xl/workbook.xml"), "workbook");
            String id = null;
            for (String tag; !(tag = next()).isEmpty();) {
                if (tag.equals("sheet")) {
                    if (id != null) throw invalid("Use a single worksheet.");
                    id = xml.getAttributeValue(REL, "id");
                    if (id == null || id.isBlank()) throw invalid("Missing worksheet ID.");
                }
            }
            open(parts.get("xl/_rels/workbook.xml.rels"), "Relationships");
            String sheet = null;
            for (String tag; !(tag = next()).isEmpty();) {
                if (tag.equals("Relationship") && (REL + "/worksheet").equals(attr("Type"))) {
                    if (sheet != null || id == null || !id.equals(attr("Id")) || "External".equals(attr("TargetMode"))) {
                        throw invalid("Use a single embedded worksheet.");
                    }
                    String target = attr("Target");
                    if (target == null) throw invalid("Missing worksheet path.");
                    sheet = target.startsWith("/") ? target.substring(1) : "xl/" + target;
                }
            }
            if (sheet == null || !sheet.matches("xl/worksheets/[^/]+\\.xml")
                    || parts.keySet().stream().filter(s -> s.matches("xl/worksheets/[^/]+\\.xml")).count() != 1) {
                throw invalid("Use a single worksheet.");
            }
            return sheet;
        }

        void loadStyles(byte[] data) throws XMLStreamException {
            if (data == null) return;
            open(data, "styleSheet");
            for (String tag; !(tag = next()).isEmpty();) {
                if (tag.equals("xf") && path.contains("cellXfs")) {
                    if (formats.size() >= 4096) throw invalid("Too many cell styles.");
                    formats.add(attr("numFmtId"));
                }
            }
        }

        void loadStrings(byte[] data) throws XMLStreamException {
            if (data == null) return;
            open(data, "sst");
            for (String tag; !(tag = next()).isEmpty();) {
                if (tag.equals("si")) {
                    if (strings.size() >= 40000) throw invalid("Too many shared strings.");
                    strings.add(textUntil("/si", "t"));
                }
            }
        }

        private String textUntil(String end, String field) throws XMLStreamException {
            var result = new StringBuilder();
            for (String tag; !(tag = next()).equals(end);) {
                if (tag.isEmpty() || tag.equals("f")) throw invalid("Invalid cell or formula. Use text values.");
                if (tag.equals("#") && field.equals(path.peek()) && !path.contains("rPh")) {
                    if (result.length() + xml.getTextLength() > 1024) throw invalid("A cell exceeds 1024 characters.");
                    result.append(xml.getText());
                }
            }
            if (!field.equals("t")) return result.toString();
            return java.util.regex.Pattern.compile("_x([0-9A-Fa-f]{4})_").matcher(result)
                    .replaceAll(m -> java.util.regex.Matcher.quoteReplacement(
                            String.valueOf((char) Integer.parseInt(m.group(1), 16))));
        }

        List<Row> rows(byte[] data) throws XMLStreamException {
            open(data, "worksheet");
            var rows = new ArrayList<Row>();
            int previous = 0;
            boolean barcode = false;
            boolean table = false;
            for (String tag; !(tag = next()).isEmpty();) {
                if (tag.equals("sheetData")) {
                    if (table || path.size() != 2) throw invalid("Invalid worksheet data.");
                    table = true;
                }
                if (tag.equals("c") || tag.equals("f") || tag.equals("mergeCell")) throw invalid("Unsupported worksheet layout.");
                if (!tag.equals("row")) continue;
                if (!path.contains("sheetData") || path.size() != 3) throw invalid("Unexpected worksheet row.");
                int row = attr("r") == null ? previous + 1 : Integer.parseInt(attr("r"));
                if (row <= previous || row > MAX_ROWS + 1) throw invalid("Use ascending rows and at most 10000 data rows.");
                if (previous == 0 && row != 1) throw invalid(HEADERS);
                previous = row;
                String[] cells = rowValues(row);
                if (row == 1) {
                    if (!"SeatLabel".equals(cells[0]) || !"TicketNumber".equals(cells[1])
                            || !(cells[2].isEmpty() || "Barcode".equals(cells[2]))) throw invalid(HEADERS);
                    barcode = !cells[2].isEmpty();
                    continue;
                }
                if (!barcode && !cells[2].isBlank()) throw invalid(HEADERS);
                if (cells[1].isBlank() && cells[2].isBlank()) continue;
                if (cells[1].isBlank()) throw invalid("Row " + row + ": TicketNumber is required.");
                if (cells[0].isBlank()) throw invalid("Row " + row + ": SeatLabel is required.");
                rows.add(new Row(row, cells[0], cells[1], cells[2].isBlank() ? null : cells[2]));
            }
            if (previous == 0) throw invalid(HEADERS);
            return List.copyOf(rows);
        }

        private String[] rowValues(int row) throws XMLStreamException {
            String[] cells = {"", "", ""};
            int column = -1;
            for (String tag; !(tag = next()).equals("/row");) {
                if (tag.equals("#") && xml.isWhiteSpace()) continue;
                if (!tag.equals("c")) throw invalid("Unexpected content on row " + row + ".");
                String ref = attr("r");
                int index = ref == null ? column + 1 : ref.isEmpty() ? -1 : ref.charAt(0) - 'A';
                if (index <= column || index > 2 || (ref != null && !ref.substring(1).equals(String.valueOf(row)))) {
                    throw invalid("Row " + row + ": use only columns A, B and optional C, in order.");
                }
                column = index;
                cells[column] = cell(String.valueOf((char) ('A' + column)) + row);
            }
            return cells;
        }

        private String cell(String ref) throws XMLStreamException {
            String type = attr("t"), style = attr("s"), value = null;
            for (String tag; !(tag = next()).equals("/c");) {
                if (tag.equals("#") && xml.isWhiteSpace()) continue;
                if (tag.equals("f")) throw invalid("Cell " + ref + ": formulas are not allowed. Paste values as text.");
                if (value != null) throw invalid("Duplicate value in " + ref + ".");
                if (tag.equals("is") && "inlineStr".equals(type)) {
                    value = textUntil("/is", "t");
                } else if (tag.equals("v") && !"inlineStr".equals(type)) {
                    value = textUntil("/v", "v");
                } else {
                    throw invalid("Unexpected value in " + ref + ".");
                }
            }
            if (value == null || value.isEmpty()) return "";
            if ("inlineStr".equals(type) || "str".equals(type)) return value;
            if ("s".equals(type)) {
                int index = Integer.parseInt(value);
                if (index < 0 || index >= strings.size()) throw invalid("Invalid shared string in " + ref + ".");
                return strings.get(index);
            }
            int index = style == null ? 0 : Integer.parseInt(style);
            String format = formats.isEmpty() && index == 0 ? "0"
                    : index >= 0 && index < formats.size() ? formats.get(index) : null;
            if ((type == null || type.equals("n")) && ("0".equals(format) || "49".equals(format))
                    && value.matches("0|[1-9][0-9]{0,14}")) return value;
            throw invalid("Cell " + ref + ": use text for formatted, scientific or long identifiers.");
        }
    }
}
