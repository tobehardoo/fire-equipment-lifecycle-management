package com.firesafety.service;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EquipmentWorkbookTest {
    @Test
    void preservesTextIdentifiersAndNativeExcelDates() throws Exception {
        byte[] file;
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            String[] names = {"器材编号", "型号编码", "点位编码", "生产日期", "出厂序列号"};
            for (int column = 0; column < names.length; column++) {
                header.createCell(column).setCellValue(names[column]);
            }
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("0007");
            row.createCell(1).setCellValue("FE-1");
            row.createCell(2).setCellValue("A-1F");
            var dateCell = row.createCell(3);
            var style = workbook.createCellStyle();
            style.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));
            dateCell.setCellStyle(style);
            dateCell.setCellValue(LocalDate.of(2025, 2, 3));
            workbook.write(output);
            file = output.toByteArray();
        }

        var rows = EquipmentWorkbook.read(file);
        assertEquals(1, rows.size());
        assertEquals("0007", rows.get(0).equipmentNo());
        assertEquals("2025-02-03", rows.get(0).producedAt());
    }

    @Test
    void rejectsNonWorkbookInputWithBusinessError() {
        assertThrows(com.firesafety.common.exception.BusinessException.class,
                () -> EquipmentWorkbook.read(new byte[]{1, 2, 3}));
    }
}
