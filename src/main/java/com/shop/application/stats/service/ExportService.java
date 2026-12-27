package com.shop.application.stats.service;

import com.opencsv.CSVWriter;
import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderStatus;
import com.shop.application.order.entity.SellingMode;
import com.shop.application.order.service.AdminOrderService;
import com.shop.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFSheet;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Orders export (CSV with UTF-8 BOM for Excel, or styled native XLSX report). */
@Service
@RequiredArgsConstructor
public class ExportService {

    private static final String[] HEADER = {
            "Order number", "Created at", "Status", "Mode", "Customer", "Phone",
            "Telegram", "Items", "Item count", "Subtotal", "Discount", "Total",
            "Marked paid at", "Confirmed at", "Confirmed by", "Completed at",
            "Reject count", "Note"
    };

    private static final int[] COL_WIDTHS = {
            16, 19, 20, 13, 22, 16,
            22, 46, 12, 14, 14, 15,
            19, 19, 30, 19,
            13, 28
    };

    private static final String FONT_FAMILY = "Calibri";

    private final AdminOrderService adminOrderService;
    private final AppProperties props;

    public record ExportFile(String filename, String contentType, byte[] bytes) {
    }

    @Transactional(readOnly = true)
    public ExportFile exportOrders(LocalDate from, LocalDate to, String format) throws IOException {
        List<Order> orders = adminOrderService.findForExport(new AdminOrderService.Filter(null, null, from, to, null));
        List<Object[]> rows = new ArrayList<>(orders.size());
        for (Order o : orders) {
            rows.add(new Object[]{
                    o.getOrderNumber(),
                    time(o.getCreatedAt()),
                    o.getStatus().name(),
                    o.getMode().name(),
                    o.getCustomerName(),
                    o.getPhone(),
                    o.getTelegramUsername() == null ? "" : "@" + o.getTelegramUsername(),
                    o.getItems().stream()
                            .map(i -> i.getProductName() + " x" + i.getQty())
                            .collect(Collectors.joining("\n")),
                    o.itemCount(),
                    o.getSubtotal(),
                    o.getDiscount(),
                    o.getTotal(),
                    time(o.getPaidMarkedAt()),
                    time(o.getConfirmedAt()),
                    o.getConfirmedBy(),
                    time(o.getCompletedAt()),
                    o.getRejectCount(),
                    o.getNote()
            });
        }
        String base = "orders_" + from + "_" + to;
        if ("xlsx".equalsIgnoreCase(format)) {
            return new ExportFile(
                    base + ".xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    xlsx(orders, rows, from, to));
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
                for (int i = 0; i < r.length; i++) {
                    line[i] = r[i] == null ? "" : r[i].toString().replace("\n", "; ");
                }
                writer.writeNext(line);
            }
        }
        return out.toByteArray();
    }

    private byte[] xlsx(List<Order> orders, List<Object[]> rows, LocalDate from, LocalDate to) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ReportStyles st = new ReportStyles(wb);
            buildOrdersSheet(wb, st, orders, rows, from, to);
            buildSummarySheet(wb, st, orders, from, to);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private void buildOrdersSheet(XSSFWorkbook wb, ReportStyles st, List<Order> orders,
                                  List<Object[]> rows, LocalDate from, LocalDate to) {
        XSSFSheet sheet = wb.createSheet("Orders");
        sheet.setDisplayGridlines(true);

        int lastCol = HEADER.length - 1;
        String shopTitle = (props.getShopName() == null || props.getShopName().isBlank()
                ? "LS BEAUTY" : props.getShopName().trim().toUpperCase()) + " ORDERS REPORT";

        // Row 0: Brand title banner
        Row titleRow = sheet.createRow(0);
        titleRow.setHeightInPoints(34);
        for (int c = 0; c <= lastCol; c++) {
            Cell cell = titleRow.createCell(c);
            cell.setCellStyle(st.banner);
        }
        titleRow.getCell(0).setCellValue(shopTitle);
        sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, lastCol));

        // Row 1: Period & metadata bar
        long paidCount = orders.stream()
                .filter(o -> o.getStatus() == OrderStatus.SUCCESS || o.getStatus() == OrderStatus.COMPLETED)
                .count();
        BigDecimal paidRevenue = orders.stream()
                .filter(o -> o.getStatus() == OrderStatus.SUCCESS || o.getStatus() == OrderStatus.COMPLETED)
                .map(Order::getTotal)
                .filter(v -> v != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Row metaRow = sheet.createRow(1);
        metaRow.setHeightInPoints(22);
        for (int c = 0; c <= lastCol; c++) {
            Cell cell = metaRow.createCell(c);
            cell.setCellStyle(st.metaBar);
        }
        metaRow.getCell(0).setCellValue(String.format(
                "Period: %s to %s   |   Generated: %s (%s)   |   Total Orders: %d   |   Paid/Completed: %d ($%,.2f)",
                from, to, time(Instant.now()), props.getTimeZone(), orders.size(), paidCount, paidRevenue));
        sheet.addMergedRegion(new CellRangeAddress(1, 1, 0, lastCol));

        // Row 2: Spacer
        Row spacer = sheet.createRow(2);
        spacer.setHeightInPoints(8);

        // Row 3: Table header
        int headerRowIdx = 3;
        Row header = sheet.createRow(headerRowIdx);
        header.setHeightInPoints(28);
        for (int i = 0; i < HEADER.length; i++) {
            Cell c = header.createCell(i);
            c.setCellValue(HEADER[i]);
            boolean right = (i == 8 || i == 9 || i == 10 || i == 11 || i == 16);
            boolean center = (i == 2 || i == 3);
            c.setCellStyle(right ? st.headerRight : (center ? st.headerCenter : st.headerLeft));
        }

        // Data rows starting at row 4
        int firstDataRowIdx = headerRowIdx + 1;
        int r = firstDataRowIdx;
        for (int idx = 0; idx < rows.size(); idx++) {
            Object[] values = rows.get(idx);
            boolean alt = (idx % 2 == 1);
            Row row = sheet.createRow(r++);

            // Auto-adjust row height when Items column has multiple lines
            String itemsStr = values[7] == null ? "" : values[7].toString();
            int lines = Math.max(1, itemsStr.split("\n").length);
            row.setHeightInPoints(lines > 1 ? Math.min(90, 16 * lines + 8) : 22);

            for (int i = 0; i < values.length; i++) {
                Cell c = row.createCell(i);
                Object v = values[i];
                if (i == 0) {
                    c.setCellValue(v == null ? "" : v.toString());
                    c.setCellStyle(alt ? st.orderNoAlt : st.orderNo);
                } else if (i == 2) {
                    String status = v == null ? "" : v.toString();
                    c.setCellValue(status);
                    c.setCellStyle(st.statusStyle(status));
                } else if (i == 3) {
                    String mode = v == null ? "" : v.toString();
                    c.setCellValue(mode);
                    c.setCellStyle("WHOLESALE".equals(mode) ? st.modeWholesale : st.modeRetail);
                } else if (v instanceof BigDecimal bd) {
                    c.setCellValue(bd.doubleValue());
                    if (i == 11) {
                        c.setCellStyle(alt ? st.moneyBoldAlt : st.moneyBold);
                    } else {
                        c.setCellStyle(alt ? st.moneyAlt : st.money);
                    }
                } else if (v instanceof Number n) {
                    c.setCellValue(n.doubleValue());
                    c.setCellStyle(alt ? st.intAlt : st.intNormal);
                } else {
                    c.setCellValue(v == null ? "" : v.toString());
                    boolean wrap = (i == 7 || i == 14 || i == 17);
                    boolean center = (i == 1 || i == 12 || i == 13 || i == 15);
                    if (wrap) {
                        c.setCellStyle(alt ? st.textWrapAlt : st.textWrap);
                    } else if (center) {
                        c.setCellStyle(alt ? st.textCenterAlt : st.textCenter);
                    } else {
                        c.setCellStyle(alt ? st.textAlt : st.text);
                    }
                }
            }
        }

        int lastDataRowIdx = r - 1;

        // Totals footer rows (using live Excel formulas)
        if (!rows.isEmpty()) {
            int excelFirst = firstDataRowIdx + 1;
            int excelLast = lastDataRowIdx + 1;

            int totalRowIdx = r++;
            Row totalRow = sheet.createRow(totalRowIdx);
            totalRow.setHeightInPoints(25);
            for (int i = 0; i <= lastCol; i++) {
                Cell c = totalRow.createCell(i);
                c.setCellStyle(st.totalLabel);
            }
            totalRow.getCell(0).setCellValue("TOTAL (ALL ORDERS)");
            sheet.addMergedRegion(new CellRangeAddress(totalRowIdx, totalRowIdx, 0, 6));
            totalRow.getCell(7).setCellValue(rows.size() + " orders");
            totalRow.getCell(7).setCellStyle(st.totalRight);

            Cell cntCell = totalRow.getCell(8);
            cntCell.setCellFormula(String.format("SUM(I%d:I%d)", excelFirst, excelLast));
            cntCell.setCellStyle(st.totalInt);

            Cell subCell = totalRow.getCell(9);
            subCell.setCellFormula(String.format("SUM(J%d:J%d)", excelFirst, excelLast));
            subCell.setCellStyle(st.totalMoney);

            Cell discCell = totalRow.getCell(10);
            discCell.setCellFormula(String.format("SUM(K%d:K%d)", excelFirst, excelLast));
            discCell.setCellStyle(st.totalMoney);

            Cell totCell = totalRow.getCell(11);
            totCell.setCellFormula(String.format("SUM(L%d:L%d)", excelFirst, excelLast));
            totCell.setCellStyle(st.totalMoney);

            // Paid & Completed revenue-only row (excludes cancelled / abandoned / pending)
            int paidRowIdx = r;
            Row paidRow = sheet.createRow(paidRowIdx);
            paidRow.setHeightInPoints(25);
            for (int i = 0; i <= lastCol; i++) {
                Cell c = paidRow.createCell(i);
                c.setCellStyle(st.paidTotalLabel);
            }
            paidRow.getCell(0).setCellValue("PAID & COMPLETED REVENUE");
            sheet.addMergedRegion(new CellRangeAddress(paidRowIdx, paidRowIdx, 0, 6));
            paidRow.getCell(7).setCellValue(paidCount + " paid orders");
            paidRow.getCell(7).setCellStyle(st.paidTotalRight);

            Cell paidCnt = paidRow.getCell(8);
            paidCnt.setCellFormula(String.format(
                    "SUMIF(C%d:C%d,\"SUCCESS\",I%d:I%d)+SUMIF(C%d:C%d,\"COMPLETED\",I%d:I%d)",
                    excelFirst, excelLast, excelFirst, excelLast,
                    excelFirst, excelLast, excelFirst, excelLast));
            paidCnt.setCellStyle(st.paidTotalInt);

            Cell paidSub = paidRow.getCell(9);
            paidSub.setCellFormula(String.format(
                    "SUMIF(C%d:C%d,\"SUCCESS\",J%d:J%d)+SUMIF(C%d:C%d,\"COMPLETED\",J%d:J%d)",
                    excelFirst, excelLast, excelFirst, excelLast,
                    excelFirst, excelLast, excelFirst, excelLast));
            paidSub.setCellStyle(st.paidTotalMoney);

            Cell paidDisc = paidRow.getCell(10);
            paidDisc.setCellFormula(String.format(
                    "SUMIF(C%d:C%d,\"SUCCESS\",K%d:K%d)+SUMIF(C%d:C%d,\"COMPLETED\",K%d:K%d)",
                    excelFirst, excelLast, excelFirst, excelLast,
                    excelFirst, excelLast, excelFirst, excelLast));
            paidDisc.setCellStyle(st.paidTotalMoney);

            Cell paidTot = paidRow.getCell(11);
            paidTot.setCellFormula(String.format(
                    "SUMIF(C%d:C%d,\"SUCCESS\",L%d:L%d)+SUMIF(C%d:C%d,\"COMPLETED\",L%d:L%d)",
                    excelFirst, excelLast, excelFirst, excelLast,
                    excelFirst, excelLast, excelFirst, excelLast));
            paidTot.setCellStyle(st.paidTotalMoney);
        }

        // Freeze header + Order number column, add auto-filter on header/data
        sheet.createFreezePane(1, firstDataRowIdx);
        int filterEndRow = Math.max(headerRowIdx, lastDataRowIdx);
        sheet.setAutoFilter(new CellRangeAddress(headerRowIdx, filterEndRow, 0, lastCol));

        for (int i = 0; i < COL_WIDTHS.length; i++) {
            sheet.setColumnWidth(i, COL_WIDTHS[i] * 256);
        }

        // Print-ready landscape setup
        sheet.setFitToPage(true);
        PrintSetup ps = sheet.getPrintSetup();
        ps.setLandscape(true);
        ps.setFitWidth((short) 1);
        ps.setFitHeight((short) 0);
        sheet.setRepeatingRows(new CellRangeAddress(headerRowIdx, headerRowIdx, 0, lastCol));
    }

    private void buildSummarySheet(XSSFWorkbook wb, ReportStyles st, List<Order> orders, LocalDate from, LocalDate to) {
        XSSFSheet sheet = wb.createSheet("Summary");
        sheet.setDisplayGridlines(true);

        String shopTitle = (props.getShopName() == null || props.getShopName().isBlank()
                ? "LS BEAUTY" : props.getShopName().trim().toUpperCase()) + " SALES SUMMARY";

        Row title = sheet.createRow(0);
        title.setHeightInPoints(34);
        for (int c = 0; c <= 4; c++) title.createCell(c).setCellStyle(st.banner);
        title.getCell(0).setCellValue(shopTitle);
        sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, 4));

        Row meta = sheet.createRow(1);
        meta.setHeightInPoints(22);
        for (int c = 0; c <= 4; c++) meta.createCell(c).setCellStyle(st.metaBar);
        meta.getCell(0).setCellValue("Period: " + from + " to " + to + "   |   Generated: " + time(Instant.now()));
        sheet.addMergedRegion(new CellRangeAddress(1, 1, 0, 4));

        // Section 1: Breakdown by Status
        int r = 3;
        Row s1Title = sheet.createRow(r++);
        s1Title.setHeightInPoints(24);
        Cell s1Cell = s1Title.createCell(0);
        s1Cell.setCellValue("Breakdown by Order Status");
        s1Cell.setCellStyle(st.sectionTitle);

        String[] statusHeaders = {"Status", "Orders", "Items", "Discount", "Total Amount"};
        Row h1 = sheet.createRow(r++);
        h1.setHeightInPoints(26);
        for (int i = 0; i < statusHeaders.length; i++) {
            Cell c = h1.createCell(i);
            c.setCellValue(statusHeaders[i]);
            c.setCellStyle(i == 0 ? st.headerLeft : st.headerRight);
        }

        Map<OrderStatus, List<Order>> byStatus = new EnumMap<>(OrderStatus.class);
        for (OrderStatus s : OrderStatus.values()) byStatus.put(s, new ArrayList<>());
        for (Order o : orders) byStatus.get(o.getStatus()).add(o);

        int idx = 0;
        for (OrderStatus status : OrderStatus.values()) {
            List<Order> group = byStatus.get(status);
            boolean alt = (idx++ % 2 == 1);
            Row row = sheet.createRow(r++);
            row.setHeightInPoints(22);

            Cell c0 = row.createCell(0);
            c0.setCellValue(status.name());
            c0.setCellStyle(st.statusStyle(status.name()));

            Cell c1 = row.createCell(1);
            c1.setCellValue(group.size());
            c1.setCellStyle(alt ? st.intAlt : st.intNormal);

            int itemSum = group.stream().mapToInt(Order::itemCount).sum();
            Cell c2 = row.createCell(2);
            c2.setCellValue(itemSum);
            c2.setCellStyle(alt ? st.intAlt : st.intNormal);

            BigDecimal discSum = group.stream().map(Order::getDiscount).filter(v -> v != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Cell c3 = row.createCell(3);
            c3.setCellValue(discSum.doubleValue());
            c3.setCellStyle(alt ? st.moneyAlt : st.money);

            BigDecimal totSum = group.stream().map(Order::getTotal).filter(v -> v != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Cell c4 = row.createCell(4);
            c4.setCellValue(totSum.doubleValue());
            c4.setCellStyle(alt ? st.moneyBoldAlt : st.moneyBold);
        }

        // Section 2: Paid & Completed by Selling Mode
        r += 2;
        Row s2Title = sheet.createRow(r++);
        s2Title.setHeightInPoints(24);
        Cell s2Cell = s2Title.createCell(0);
        s2Cell.setCellValue("Paid & Completed Revenue by Selling Mode");
        s2Cell.setCellStyle(st.sectionTitle);

        String[] modeHeaders = {"Selling Mode", "Paid Orders", "Items", "Discount", "Paid Revenue"};
        Row h2 = sheet.createRow(r++);
        h2.setHeightInPoints(26);
        for (int i = 0; i < modeHeaders.length; i++) {
            Cell c = h2.createCell(i);
            c.setCellValue(modeHeaders[i]);
            c.setCellStyle(i == 0 ? st.headerLeft : st.headerRight);
        }

        List<Order> paidOrders = orders.stream()
                .filter(o -> o.getStatus() == OrderStatus.SUCCESS || o.getStatus() == OrderStatus.COMPLETED)
                .toList();

        int mIdx = 0;
        for (SellingMode mode : SellingMode.values()) {
            List<Order> group = paidOrders.stream().filter(o -> o.getMode() == mode).toList();
            boolean alt = (mIdx++ % 2 == 1);
            Row row = sheet.createRow(r++);
            row.setHeightInPoints(22);

            Cell c0 = row.createCell(0);
            c0.setCellValue(mode.name());
            c0.setCellStyle(mode == SellingMode.WHOLESALE ? st.modeWholesale : st.modeRetail);

            Cell c1 = row.createCell(1);
            c1.setCellValue(group.size());
            c1.setCellStyle(alt ? st.intAlt : st.intNormal);

            Cell c2 = row.createCell(2);
            c2.setCellValue(group.stream().mapToInt(Order::itemCount).sum());
            c2.setCellStyle(alt ? st.intAlt : st.intNormal);

            BigDecimal discSum = group.stream().map(Order::getDiscount).filter(v -> v != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Cell c3 = row.createCell(3);
            c3.setCellValue(discSum.doubleValue());
            c3.setCellStyle(alt ? st.moneyAlt : st.money);

            BigDecimal revSum = group.stream().map(Order::getTotal).filter(v -> v != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Cell c4 = row.createCell(4);
            c4.setCellValue(revSum.doubleValue());
            c4.setCellStyle(alt ? st.moneyBoldAlt : st.moneyBold);
        }

        // Grand Paid Total row
        Row grand = sheet.createRow(r);
        grand.setHeightInPoints(25);
        Cell g0 = grand.createCell(0);
        g0.setCellValue("TOTAL PAID REVENUE");
        g0.setCellStyle(st.paidTotalLabel);

        Cell g1 = grand.createCell(1);
        g1.setCellValue(paidOrders.size());
        g1.setCellStyle(st.paidTotalInt);

        Cell g2 = grand.createCell(2);
        g2.setCellValue(paidOrders.stream().mapToInt(Order::itemCount).sum());
        g2.setCellStyle(st.paidTotalInt);

        BigDecimal allPaidDisc = paidOrders.stream().map(Order::getDiscount).filter(v -> v != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Cell g3 = grand.createCell(3);
        g3.setCellValue(allPaidDisc.doubleValue());
        g3.setCellStyle(st.paidTotalMoney);

        BigDecimal allPaidRev = paidOrders.stream().map(Order::getTotal).filter(v -> v != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Cell g4 = grand.createCell(4);
        g4.setCellValue(allPaidRev.doubleValue());
        g4.setCellStyle(st.paidTotalMoney);

        int[] widths = {24, 16, 14, 16, 20};
        for (int i = 0; i < widths.length; i++) sheet.setColumnWidth(i, widths[i] * 256);

        sheet.setFitToPage(true);
        PrintSetup ps = sheet.getPrintSetup();
        ps.setLandscape(false);
        ps.setFitWidth((short) 1);
        ps.setFitHeight((short) 1);
    }

    private String time(Instant t) {
        return t == null ? "" : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(props.zone()).format(t);
    }

    // ------------------------------------------------------------------ workbook styles

    private static final class ReportStyles {
        // Aligned 1:1 with LS Beauty system theme (frontend/src/theme/shop.ts & StatusChip.tsx)
        private static final XSSFColor INK = rgb(25, 26, 31);           // #191A1F (SHOP.ink)
        private static final XSSFColor BRAND_ORANGE = rgb(255, 109, 51); // #FF6D33 (primary.main)
        private static final XSSFColor BRAND_DARK = rgb(229, 86, 30);   // #E5561E (primary.dark)
        private static final XSSFColor WARM_TINT = rgb(255, 243, 236);  // #FFF3EC (SHOP.tint)
        private static final XSSFColor TINT_STRONG = rgb(255, 227, 212); // #FFE3D4 (SHOP.tintStrong)
        private static final XSSFColor CANVAS = rgb(251, 248, 245);     // #FBF8F5 (SHOP.canvas)
        private static final XSSFColor WHITE = rgb(255, 255, 255);      // #FFFFFF (SHOP.surface)
        private static final XSSFColor LINE = rgb(239, 232, 226);       // #EFE8E2 (SHOP.line)
        private static final XSSFColor MUTED = rgb(111, 106, 102);      // #6F6A66 (SHOP.muted)

        // Exact STATUS_COLORS from frontend/src/components/common/StatusChip.tsx
        private static final XSSFColor PENDING_BG = rgb(255, 247, 237); // #FFF7ED
        private static final XSSFColor PENDING_FG = rgb(194, 65, 12);   // #C2410C
        private static final XSSFColor SUBMIT_BG = rgb(255, 251, 235);  // #FFFBEB
        private static final XSSFColor SUBMIT_FG = rgb(180, 83, 9);     // #B45309
        private static final XSSFColor SUCCESS_BG = rgb(240, 253, 244); // #F0FDF4
        private static final XSSFColor SUCCESS_FG = rgb(21, 128, 61);   // #15803D
        private static final XSSFColor COMPLETE_BG = rgb(239, 246, 255); // #EFF6FF
        private static final XSSFColor COMPLETE_FG = rgb(29, 78, 216);  // #1D4ED8
        private static final XSSFColor ABANDON_BG = rgb(249, 250, 251); // #F9FAFB
        private static final XSSFColor ABANDON_FG = rgb(75, 85, 99);    // #4B5563
        private static final XSSFColor CANCEL_BG = rgb(254, 242, 242);  // #FEF2F2
        private static final XSSFColor CANCEL_FG = rgb(185, 28, 28);    // #B91C1C

        final XSSFCellStyle banner;
        final XSSFCellStyle metaBar;
        final XSSFCellStyle sectionTitle;
        final XSSFCellStyle headerLeft;
        final XSSFCellStyle headerCenter;
        final XSSFCellStyle headerRight;

        final XSSFCellStyle orderNo;
        final XSSFCellStyle orderNoAlt;
        final XSSFCellStyle text;
        final XSSFCellStyle textAlt;
        final XSSFCellStyle textCenter;
        final XSSFCellStyle textCenterAlt;
        final XSSFCellStyle textWrap;
        final XSSFCellStyle textWrapAlt;
        final XSSFCellStyle intNormal;
        final XSSFCellStyle intAlt;
        final XSSFCellStyle money;
        final XSSFCellStyle moneyAlt;
        final XSSFCellStyle moneyBold;
        final XSSFCellStyle moneyBoldAlt;

        final XSSFCellStyle modeWholesale;
        final XSSFCellStyle modeRetail;

        final XSSFCellStyle totalLabel;
        final XSSFCellStyle totalRight;
        final XSSFCellStyle totalInt;
        final XSSFCellStyle totalMoney;

        final XSSFCellStyle paidTotalLabel;
        final XSSFCellStyle paidTotalRight;
        final XSSFCellStyle paidTotalInt;
        final XSSFCellStyle paidTotalMoney;

        private final Map<String, XSSFCellStyle> statuses;

        ReportStyles(XSSFWorkbook wb) {
            short moneyFmt = wb.createDataFormat().getFormat("$#,##0.00");
            short intFmt = wb.createDataFormat().getFormat("#,##0");

            XSSFFont fBanner = font(wb, 15, true, WHITE);
            XSSFFont fMeta = font(wb, 10, false, MUTED);
            XSSFFont fSection = font(wb, 12, true, INK);
            XSSFFont fHeader = font(wb, 10, true, WHITE);
            XSSFFont fNormal = font(wb, 10, false, INK);
            XSSFFont fBold = font(wb, 10, true, INK);
            XSSFFont fGreenBold = font(wb, 10, true, SUCCESS_FG);

            banner = base(wb, fBanner, INK, HorizontalAlignment.LEFT, false);
            banner.setIndention((short) 1);
            banner.setBorderBottom(BorderStyle.MEDIUM);
            banner.setBottomBorderColor(BRAND_ORANGE);

            metaBar = base(wb, fMeta, CANVAS, HorizontalAlignment.LEFT, false);
            metaBar.setIndention((short) 1);
            metaBar.setBorderBottom(BorderStyle.THIN);
            metaBar.setBottomBorderColor(LINE);

            sectionTitle = base(wb, fSection, WHITE, HorizontalAlignment.LEFT, false);

            headerLeft = headerStyle(wb, fHeader, HorizontalAlignment.LEFT);
            headerCenter = headerStyle(wb, fHeader, HorizontalAlignment.CENTER);
            headerRight = headerStyle(wb, fHeader, HorizontalAlignment.RIGHT);

            orderNo = dataCell(wb, fBold, WHITE, HorizontalAlignment.LEFT, false);
            orderNoAlt = dataCell(wb, fBold, CANVAS, HorizontalAlignment.LEFT, false);

            text = dataCell(wb, fNormal, WHITE, HorizontalAlignment.LEFT, false);
            textAlt = dataCell(wb, fNormal, CANVAS, HorizontalAlignment.LEFT, false);

            textCenter = dataCell(wb, fNormal, WHITE, HorizontalAlignment.CENTER, false);
            textCenterAlt = dataCell(wb, fNormal, CANVAS, HorizontalAlignment.CENTER, false);

            textWrap = dataCell(wb, fNormal, WHITE, HorizontalAlignment.LEFT, true);
            textWrapAlt = dataCell(wb, fNormal, CANVAS, HorizontalAlignment.LEFT, true);

            intNormal = dataCell(wb, fNormal, WHITE, HorizontalAlignment.RIGHT, false);
            intNormal.setDataFormat(intFmt);
            intAlt = dataCell(wb, fNormal, CANVAS, HorizontalAlignment.RIGHT, false);
            intAlt.setDataFormat(intFmt);

            money = dataCell(wb, fNormal, WHITE, HorizontalAlignment.RIGHT, false);
            money.setDataFormat(moneyFmt);
            moneyAlt = dataCell(wb, fNormal, CANVAS, HorizontalAlignment.RIGHT, false);
            moneyAlt.setDataFormat(moneyFmt);

            moneyBold = dataCell(wb, fBold, WHITE, HorizontalAlignment.RIGHT, false);
            moneyBold.setDataFormat(moneyFmt);
            moneyBoldAlt = dataCell(wb, fBold, CANVAS, HorizontalAlignment.RIGHT, false);
            moneyBoldAlt.setDataFormat(moneyFmt);

            modeWholesale = badge(wb, WARM_TINT, BRAND_DARK, true);
            modeRetail = badge(wb, CANVAS, MUTED, false);

            statuses = Map.of(
                    "PENDING", badge(wb, PENDING_BG, PENDING_FG, true),
                    "PAYMENT_SUBMITTED", badge(wb, SUBMIT_BG, SUBMIT_FG, true),
                    "SUCCESS", badge(wb, SUCCESS_BG, SUCCESS_FG, true),
                    "COMPLETED", badge(wb, COMPLETE_BG, COMPLETE_FG, true),
                    "ABANDONED", badge(wb, ABANDON_BG, ABANDON_FG, true),
                    "CANCELLED", badge(wb, CANCEL_BG, CANCEL_FG, true)
            );

            totalLabel = totalCell(wb, fBold, WARM_TINT, HorizontalAlignment.LEFT, BorderStyle.MEDIUM, BRAND_ORANGE);
            totalRight = totalCell(wb, fBold, WARM_TINT, HorizontalAlignment.RIGHT, BorderStyle.MEDIUM, BRAND_ORANGE);
            totalInt = totalCell(wb, fBold, WARM_TINT, HorizontalAlignment.RIGHT, BorderStyle.MEDIUM, BRAND_ORANGE);
            totalInt.setDataFormat(intFmt);
            totalMoney = totalCell(wb, fBold, WARM_TINT, HorizontalAlignment.RIGHT, BorderStyle.MEDIUM, BRAND_ORANGE);
            totalMoney.setDataFormat(moneyFmt);

            paidTotalLabel = totalCell(wb, fGreenBold, SUCCESS_BG, HorizontalAlignment.LEFT, BorderStyle.THIN, SUCCESS_FG);
            paidTotalRight = totalCell(wb, fGreenBold, SUCCESS_BG, HorizontalAlignment.RIGHT, BorderStyle.THIN, SUCCESS_FG);
            paidTotalInt = totalCell(wb, fGreenBold, SUCCESS_BG, HorizontalAlignment.RIGHT, BorderStyle.THIN, SUCCESS_FG);
            paidTotalInt.setDataFormat(intFmt);
            paidTotalMoney = totalCell(wb, fGreenBold, SUCCESS_BG, HorizontalAlignment.RIGHT, BorderStyle.THIN, SUCCESS_FG);
            paidTotalMoney.setDataFormat(moneyFmt);
        }

        XSSFCellStyle statusStyle(String status) {
            return statuses.getOrDefault(status, textCenter);
        }

        private static XSSFCellStyle headerStyle(XSSFWorkbook wb, XSSFFont f, HorizontalAlignment align) {
            XSSFCellStyle s = base(wb, f, BRAND_DARK, align, true);
            s.setBorderBottom(BorderStyle.MEDIUM);
            s.setBottomBorderColor(INK);
            return s;
        }

        private static XSSFCellStyle dataCell(XSSFWorkbook wb, XSSFFont f, XSSFColor bg,
                                              HorizontalAlignment align, boolean wrap) {
            XSSFCellStyle s = base(wb, f, bg, align, wrap);
            applyThinBorders(s);
            return s;
        }

        private static XSSFCellStyle badge(XSSFWorkbook wb, XSSFColor bg, XSSFColor fg, boolean bold) {
            XSSFCellStyle s = base(wb, font(wb, 9, bold, fg), bg, HorizontalAlignment.CENTER, false);
            applyThinBorders(s);
            return s;
        }

        private static XSSFCellStyle totalCell(XSSFWorkbook wb, XSSFFont f, XSSFColor bg,
                                               HorizontalAlignment align, BorderStyle top, XSSFColor topColor) {
            XSSFCellStyle s = base(wb, f, bg, align, false);
            applyThinBorders(s);
            s.setBorderTop(top);
            s.setTopBorderColor(topColor);
            s.setBorderBottom(BorderStyle.DOUBLE);
            s.setBottomBorderColor(topColor);
            return s;
        }

        private static XSSFCellStyle base(XSSFWorkbook wb, XSSFFont f, XSSFColor bg,
                                          HorizontalAlignment align, boolean wrap) {
            XSSFCellStyle s = wb.createCellStyle();
            s.setFont(f);
            s.setFillForegroundColor(bg);
            s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            s.setAlignment(align);
            s.setVerticalAlignment(VerticalAlignment.CENTER);
            s.setWrapText(wrap);
            return s;
        }

        private static void applyThinBorders(XSSFCellStyle s) {
            s.setBorderTop(BorderStyle.THIN);
            s.setTopBorderColor(LINE);
            s.setBorderBottom(BorderStyle.THIN);
            s.setBottomBorderColor(LINE);
            s.setBorderLeft(BorderStyle.THIN);
            s.setLeftBorderColor(LINE);
            s.setBorderRight(BorderStyle.THIN);
            s.setRightBorderColor(LINE);
        }

        private static XSSFFont font(XSSFWorkbook wb, int size, boolean bold, XSSFColor color) {
            XSSFFont f = wb.createFont();
            f.setFontName(FONT_FAMILY);
            f.setFontHeightInPoints((short) size);
            f.setBold(bold);
            f.setColor(color);
            return f;
        }

        private static XSSFColor rgb(int r, int g, int b) {
            return new XSSFColor(new byte[]{(byte) r, (byte) g, (byte) b}, null);
        }
    }
}
