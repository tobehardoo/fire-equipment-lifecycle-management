package com.firesafety.service;

import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class EquipmentWorkbook {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int MAX_ROWS = 1000;
    private static final List<String> HEADERS = List.of("器材编号", "型号编码", "点位编码", "生产日期", "出厂序列号");

    static {
        ZipSecureFile.setMaxEntrySize(16L * 1024 * 1024);
        ZipSecureFile.setMaxFileCount(100);
    }

    private EquipmentWorkbook() {
    }

    static byte[] template() throws IOException {
        try (var workbook = new XSSFWorkbook(); var buffer = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("器材台账");
            var header = sheet.createRow(0);
            var text = workbook.createCellStyle();
            text.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("@"));
            for (int column = 0; column < HEADERS.size(); column++) {
                header.createCell(column).setCellValue(HEADERS.get(column));
                sheet.setColumnWidth(column, 24 * 256);
                sheet.setDefaultColumnStyle(column, text);
            }
            sheet.createFreezePane(0, 1);
            workbook.write(buffer);
            return buffer.toByteArray();
        }
    }

    static List<RowData> read(byte[] data) {
        if (data.length == 0 || data.length > MAX_BYTES) {
            throw invalid("请选择不超过 2 MB 的 .xlsx 文件");
        }
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(data))) {
            if (workbook.getNumberOfSheets() != 1) {
                throw invalid("文件应包含一张器材台账工作表");
            }
            var sheet = workbook.getSheetAt(0);
            var header = sheet.getRow(0);
            var formatter = new DataFormatter(Locale.ROOT);
            for (int column = 0; column < HEADERS.size(); column++) {
                if (header == null || !HEADERS.get(column).equals(formatter.formatCellValue(header.getCell(column)).strip())) {
                    throw invalid("文件表头与导入模板不一致");
                }
            }
            List<RowData> rows = new ArrayList<>();
            for (var row : sheet) {
                if (row.getRowNum() == 0) {
                    continue;
                }
                var values = new ArrayList<String>(HEADERS.size());
                var errors = new ArrayList<String>();
                for (int column = 0; column < HEADERS.size(); column++) {
                    Cell cell = row.getCell(column);
                    if (cell != null && cell.getCellType() == CellType.FORMULA) {
                        errors.add(HEADERS.get(column) + "须填写固定值");
                        values.add("");
                    } else if (column == 3 && cell != null && cell.getCellType() == CellType.NUMERIC
                            && DateUtil.isCellDateFormatted(cell)) {
                        values.add(cell.getLocalDateTimeCellValue().toLocalDate().toString());
                    } else {
                        values.add(formatter.formatCellValue(cell).strip());
                    }
                }
                if (!errors.isEmpty() || values.stream().anyMatch(value -> !value.isEmpty())) {
                    rows.add(new RowData(row.getRowNum() + 1, values.get(0), values.get(1), values.get(2),
                            values.get(3), values.get(4), List.copyOf(errors)));
                }
                if (rows.size() > MAX_ROWS) {
                    throw invalid("每批最多导入 1000 台器材");
                }
            }
            if (rows.isEmpty()) {
                throw invalid("表格内没有要导入的器材");
            }
            return List.copyOf(rows);
        } catch (BusinessException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw invalid("无法读取 .xlsx 文件，请检查文件格式并使用导入模板");
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ResultCode.PARAM_ERROR, message);
    }

    record RowData(int row, String equipmentNo, String modelCode, String locationCode, String producedAt,
                   String serialNo, List<String> errors) {
    }
}
