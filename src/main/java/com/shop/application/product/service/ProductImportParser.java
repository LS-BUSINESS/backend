package com.shop.application.product.service;

import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.exceptions.CsvException;
import com.shop.common.ApiException;
import com.shop.application.product.dto.ProductDtos.ProductInput;
import com.shop.application.product.dto.ProductDtos.TierInput;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses CSV / Excel product sheets into {@link ProductInput} rows (same format as the bulk API).
 * <p>
 * Columns (header row, case-insensitive): name, brand, category (slug or name), retailPrice, salePrice,
 * unitsPerBox, moq, stock, description, howToUse, images ("url1|url2"), tiers ("1-4:288;5-9:276;10+:264"),
 * featured, active.
 * <p>
 * Unparseable numbers are kept as null so the row fails validation with a clear message.
 */
@Component
public class ProductImportParser {

    public static final int MAX_ROWS = ProductService.MAX_BULK_ROWS;

    public List<ProductInput> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("EMPTY_FILE", "Please choose a CSV or Excel file");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        try (InputStream in = file.getInputStream()) {
            List<Map<String, String>> rows;
            if (name.endsWith(".xlsx") || name.endsWith(".xls")) {
                rows = readExcel(in);
            } else if (name.endsWith(".csv") || name.endsWith(".txt")) {
                rows = readCsv(new InputStreamReader(in, StandardCharsets.UTF_8));
            } else {
                throw ApiException.badRequest("UNSUPPORTED_FILE", "Only .csv and .xlsx files are supported");
            }
            if (rows.size() > MAX_ROWS) {
                throw ApiException.badRequest("TOO_MANY_ROWS", "At most " + MAX_ROWS + " rows per import");
            }
            return rows.stream().map(ProductImportParser::toInput).toList();
        } catch (IOException | CsvException e) {
            throw ApiException.badRequest("INVALID_FILE", "Could not read the file: " + e.getMessage());
        }
    }

    List<Map<String, String>> readCsv(Reader reader) throws IOException, CsvException {
        try (CSVReader csv = new CSVReaderBuilder(reader)
                .withCSVParser(new CSVParserBuilder().withSeparator(',').build()).build()) {
            List<String[]> all = csv.readAll();
            if (all.isEmpty()) return List.of();
            String[] header = Arrays.stream(all.get(0)).map(ProductImportParser::key).toArray(String[]::new);
            List<Map<String, String>> rows = new ArrayList<>();
            for (int i = 1; i < all.size(); i++) {
                String[] line = all.get(i);
                if (Arrays.stream(line).allMatch(s -> s == null || s.isBlank())) continue;
                Map<String, String> row = new HashMap<>();
                for (int c = 0; c < header.length && c < line.length; c++) {
                    row.put(header[c], line[c]);
                }
                rows.add(row);
            }
            return rows;
        }
    }

    List<Map<String, String>> readExcel(InputStream in) throws IOException {
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.US);
            Row headerRow = sheet.getRow(sheet.getFirstRowNum());
            if (headerRow == null) return List.of();
            List<String> header = new ArrayList<>();
            for (Cell cell : headerRow) {
                while (header.size() < cell.getColumnIndex()) header.add("");
                header.add(key(fmt.formatCellValue(cell)));
            }
            List<Map<String, String>> rows = new ArrayList<>();
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<String, String> map = new HashMap<>();
                boolean any = false;
                for (int c = 0; c < header.size(); c++) {
                    Cell cell = row.getCell(c);
                    String value = cell == null ? "" : fmt.formatCellValue(cell).trim();
                    if (!value.isEmpty()) any = true;
                    map.put(header.get(c), value);
                }
                if (any) rows.add(map);
            }
            return rows;
        }
    }

    static ProductInput toInput(Map<String, String> r) {
        return new ProductInput(
                str(r, "name"),
                str(r, "brand"),
                null,
                str(r, "category"),
                str(r, "description"),
                firstNonNull(str(r, "howtouse"), str(r, "how_to_use")),
                images(str(r, "images")),
                decimal(firstNonNull(str(r, "retailprice"), str(r, "retail_price"))),
                decimal(firstNonNull(str(r, "saleprice"), str(r, "sale_price"))),
                integer(firstNonNull(str(r, "unitsperbox"), str(r, "units_per_box"))),
                integer(str(r, "moq")),
                integer(str(r, "stock")),
                bool(str(r, "featured")),
                bool(str(r, "active")),
                tiers(str(r, "tiers")));
    }

    /** "1-4:288;5-9:276;10+:264" */
    static List<TierInput> tiers(String s) {
        if (s == null || s.isBlank()) return List.of();
        List<TierInput> list = new ArrayList<>();
        for (String part : s.split("[;\\n]")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String[] kv = p.split(":");
            if (kv.length != 2) {
                list.add(new TierInput(null, null, null));
                continue;
            }
            String range = kv[0].trim();
            BigDecimal price = decimal(kv[1]);
            Integer min;
            Integer max;
            if (range.endsWith("+")) {
                min = integer(range.substring(0, range.length() - 1));
                max = null;
            } else if (range.contains("-")) {
                String[] mm = range.split("-");
                min = integer(mm[0]);
                max = mm.length > 1 ? integer(mm[1]) : null;
            } else {
                min = integer(range);
                max = min;
            }
            list.add(new TierInput(min, max, price));
        }
        return list;
    }

    private static List<String> images(String s) {
        if (s == null || s.isBlank()) return List.of();
        return Arrays.stream(s.split("[|,\\n]")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private static String key(String header) {
        return header == null ? "" : header.trim().toLowerCase(Locale.ROOT).replace(" ", "").replace("\uFEFF", "");
    }

    private static String str(Map<String, String> r, String k) {
        String v = r.get(k);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private static BigDecimal decimal(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return new BigDecimal(s.trim().replace("$", "").replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer integer(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return new BigDecimal(s.trim().replace(",", "")).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    private static Boolean bool(String s) {
        if (s == null || s.isBlank()) return null;
        return switch (s.trim().toLowerCase(Locale.ROOT)) {
            case "1", "true", "yes", "y", "x" -> true;
            default -> false;
        };
    }
}
