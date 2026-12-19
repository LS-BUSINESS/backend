package com.shop.application.stats.service;

import com.opencsv.CSVWriter;
import com.shop.config.AppProperties;
import com.shop.application.order.service.AdminOrderService;
import com.shop.application.order.entity.Order;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Orders export (CSV with UTF-8 BOM for Excel, or native XLSX). */
@Service
@RequiredArgsConstructor
public class ExportService {

    private static final String[] HEADER = {"Order number", "Created at", "Status", "Mode", "Customer", "Phone",
            "Telegram", "Items", "Item count", "Subtotal", "Discount", "Total", "Marked paid at", "Confirmed at",
            "Confirmed by", "Completed at", "Reject count", "Note"};

    private final AdminOrderService adminOrderService;
    private final AppProperties props;

    public record ExportFile(String filename, String contentType, byte[] bytes) {
    }

    @Transactional(readOnly = true)
    public ExportFile exportOrders(LocalDate from, LocalDate to, String format) throws IOException {
        List<Order> orders = adminOrderService.findForExport(new AdminOrderService.Filter(null, null, from, to, null));
        List<Object[]> rows = new ArrayList<>(orders.size());
        for (Order o : orders) {
            rows.add(new Object[]{o.getOrderNumber(), time(o.getCreatedAt()), o.getStatus().name(), o.getMode().name(),
                    o.getCustomerName(), o.getPhone(), o.getTelegramUsername() == null ? "" : "@" + o.getTelegramUsername(),
                    o.getItems().stream().map(i -> i.getProductName() + " x" + i.getQty())
                            .collect(Collectors.joining("; ")),
                    o.itemCount(), o.getSubtotal(), o.getDiscount(), o.getTotal(), time(o.getPaidMarkedAt()),
                    time(o.getConfirmedAt()), o.getConfirmedBy(), time(o.getCompletedAt()), o.getRejectCount(),
                    o.getNote()});
        }
        String base = "orders_" + from + "_" + to;
        if ("xlsx".equalsIgnoreCase(format)) {
            return new ExportFile(base + ".xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx(rows));
        }
        return new ExportFile(base + ".csv", "text/csv; charset=UTF-8", csv(rows));
    }

    private byte[] csv(List<Object[]> rows) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        try (CSVWriter writer = new CSVWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            writer.writeNext(HEADER);
            for (Object[] r : rows) {
                String[] line = new String[r.length];
                for (int i = 0; i < r.length; i++) line[i] = r[i] == null ? "" : r[i].toString();
                writer.writeNext(line);
            }
        }
        return out.toByteArray();
    }

    private byte[] xlsx(List<Object[]> rows) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Orders");
            CellStyle headerStyle = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);
            CellStyle moneyStyle = wb.createCellStyle();
            moneyStyle.setDataFormat(wb.createDataFormat().getFormat("$#,##0.00"));

            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADER.length; i++) {
                Cell c = header.createCell(i);
                c.setCellValue(HEADER[i]);
                c.setCellStyle(headerStyle);
            }
            int r = 1;
            for (Object[] values : rows) {
                Row row = sheet.createRow(r++);
                for (int i = 0; i < values.length; i++) {
                    Cell c = row.createCell(i);
                    Object v = values[i];
                    if (v instanceof BigDecimal bd) {
                        c.setCellValue(bd.doubleValue());
                        c.setCellStyle(moneyStyle);
                    } else if (v instanceof Number n) {
                        c.setCellValue(n.doubleValue());
                    } else {
                        c.setCellValue(v == null ? "" : v.toString());
                    }
                }
            }
            sheet.createFreezePane(0, 1);
            for (int i = 0; i < HEADER.length; i++) sheet.setColumnWidth(i, i == 7 ? 60 * 256 : 18 * 256);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private String time(Instant t) {
        return t == null ? "" : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(props.zone()).format(t);
    }
}
