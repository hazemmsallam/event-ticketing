package com.eventticketing.reservation.service;

import com.eventticketing.common.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.*;

import static org.assertj.core.api.Assertions.*;

public class TicketWorkbookTest {
    private static final String SHEET = "xl/worksheets/sheet1.xml";
    private static final String B = "<c r=\"B2\" s=\"1\"/>";
    private static final String C = "<c r=\"C2\" s=\"1\"/>";

    @Test
    void templateRoundTripsTextIdentifiersAndSkipsUnfilledRows() throws IOException {
        byte[] template = TicketWorkbook.template(List.of("A&<1>", "002", "Balcony"));
        assertThat(TicketWorkbook.read(template)).isEmpty();
        String xml = sheet(template);
        assertThat(xml).contains(B, C, "A&amp;&lt;1&gt;", "Balcony");
        String filled = xml.replace(B, inline("B2", "00001234567890123456"))
                .replace(C, inline("C2", "0000-A"))
                .replace("r=\"B3\" s=\"1\"/>", "r=\"B3\"><v>123</v></c>");
        assertThat(TicketWorkbook.read(replace(template, SHEET, filled))).containsExactly(
                new TicketWorkbook.Row(2, "A&<1>", "00001234567890123456", "0000-A"),
                new TicketWorkbook.Row(3, "002", "123", null));
    }

    @Test
    void readsSharedRichStringsWithoutBarcodeColumn() throws IOException {
        byte[] template = TicketWorkbook.template(List.of("S1"));
        String xml = sheet(template).replace(B, "<c r=\"B2\" t=\"s\"><v>0</v></c>")
                .replace("<c r=\"C1\" t=\"inlineStr\"><is><t>Barcode</t></is></c>", "").replace(C, "");
        byte[] file = replace(replace(template, SHEET, xml), "xl/sharedStrings.xml", """
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <si><r><t>001</t></r><r><t>234</t></r></si></sst>""");
        assertThat(TicketWorkbook.read(file)).containsExactly(new TicketWorkbook.Row(2, "S1", "001234", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<v>0004</v>", "<v>2E5</v>", "<v>1234567890123456</v>", "<v>4.5</v>",
            "<f>2+3</f><v>5</v>"})
    void refusesAmbiguousNumbersAndFormulas(String cell) throws IOException {
        byte[] template = TicketWorkbook.template(List.of("S1"));
        String xml = sheet(template).replace(B, "<c r=\"B2\">" + cell + "</c>");
        assertThatThrownBy(() -> TicketWorkbook.read(replace(template, SHEET, xml)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("B2");
    }

    @Test
    void rejectsCustomFormattedNumbers() throws IOException {
        byte[] template = TicketWorkbook.template(List.of("S1"));
        String xml = sheet(template).replace(B, "<c r=\"B2\" s=\"1\"><v>4</v></c>");
        byte[] file = replace(replace(template, SHEET, xml), "xl/styles.xml", """
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <cellXfs><xf numFmtId="0"/><xf numFmtId="164"/></cellXfs></styleSheet>""");
        assertThatThrownBy(() -> TicketWorkbook.read(file)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void rejectsInvalidStructureAndMissingData() throws IOException {
        byte[] template = TicketWorkbook.template(List.of("Seat"));
        String xml = sheet(template);
        for (String bad : List.of(xml.replace(C, inline("C2", "code")), xml.replace("SeatLabel", "Label"),
                xml.replace("B2", "B3"), xml.replace("B2", "D2"), xml.replace("row r=\"2\"", "row r=\"10002\""),
                "<!DOCTYPE worksheet [<!ENTITY x SYSTEM 'file:///invalid'>]>" + xml)) {
            assertThatThrownBy(() -> TicketWorkbook.read(replace(template, SHEET, bad)))
                    .isInstanceOf(BusinessRuleException.class);
        }
        assertThatThrownBy(() -> TicketWorkbook.read(replace(template, "xl/worksheets/sheet2.xml", xml)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> TicketWorkbook.read(new byte[3 * 1024 * 1024 + 1]))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> TicketWorkbook.read(replace(template, "xl/other.xml", " ".repeat(16 * 1024 * 1024))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("16 MB");
    }

    /** Fill real template cells as text with the test identifiers. */
    public static byte[] workbook(String[]... rows) throws IOException {
        byte[] template = TicketWorkbook.template(java.util.Arrays.stream(rows).map(r -> r[0]).toList());
        String xml = sheet(template);
        for (int i = 0; i < rows.length; i++) {
            for (int j = 1; j < rows[i].length; j++) {
                String ref = (j == 1 ? "B" : "C") + (i + 2);
                xml = xml.replace("<c r=\"" + ref + "\" s=\"1\"/>", inline(ref, rows[i][j]));
            }
        }
        return replace(template, SHEET, xml);
    }

    private static String inline(String ref, String value) {
        return "<c r=\"" + ref + "\" t=\"inlineStr\"><is><t>" + value + "</t></is></c>";
    }

    private static String sheet(byte[] template) throws IOException {
        try (var in = new ZipInputStream(new ByteArrayInputStream(template))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                if (entry.getName().equals(SHEET)) return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("Missing template sheet");
    }

    private static byte[] replace(byte[] template, String path, String xml) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var in = new ZipInputStream(new ByteArrayInputStream(template)); var out = new ZipOutputStream(bytes)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                if (entry.getName().equals(path)) continue;
                out.putNextEntry(new ZipEntry(entry.getName()));
                in.transferTo(out);
                out.closeEntry();
            }
            out.putNextEntry(new ZipEntry(path));
            out.write(xml.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return bytes.toByteArray();
    }
}
