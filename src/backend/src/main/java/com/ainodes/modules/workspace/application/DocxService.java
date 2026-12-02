package com.ainodes.modules.workspace.application;

import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 将 Markdown 文本转换为标准行政公文风格的 Word (.docx) 文档。
 * 默认使用 A4 页面、宋体正文、黑体标题、标准行距和页边距。
 */
@Service
public class DocxService {

    private static final Logger log = LoggerFactory.getLogger(DocxService.class);

    // 字体常量
    private static final String FONT_TITLE = "黑体";
    private static final String FONT_BODY = "宋体";
    private static final String FONT_CODE = "Consolas";
    private static final int FONT_SIZE_TITLE = 22;   // 二号 ≈ 22pt
    private static final int FONT_SIZE_H2 = 16;      // 三号 ≈ 16pt
    private static final int FONT_SIZE_H3 = 14;      // 四号 ≈ 14pt
    private static final int FONT_SIZE_BODY = 12;     // 小四 ≈ 12pt
    private static final int FONT_SIZE_CODE = 10;

    /**
     * 将 Markdown 文本转换为 .docx 字节数组。
     */
    public byte[] convertMarkdownToDocx(String markdown, String title) {
        try (XWPFDocument doc = new XWPFDocument()) {
            setupPageLayout(doc);

            // 如果有标题，先写文档标题
            if (title != null && !title.isBlank()) {
                addTitle(doc, title.trim());
            }

            String[] lines = markdown.split("\n");
            boolean inCodeBlock = false;
            StringBuilder codeBuffer = new StringBuilder();

            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                // 代码块处理
                if (line.trim().startsWith("```")) {
                    if (inCodeBlock) {
                        addCodeBlock(doc, codeBuffer.toString());
                        codeBuffer.setLength(0);
                        inCodeBlock = false;
                    } else {
                        inCodeBlock = true;
                    }
                    continue;
                }
                if (inCodeBlock) {
                    codeBuffer.append(line).append("\n");
                    continue;
                }

                if (isTableRow(line) && i + 1 < lines.length && isTableSeparatorRow(lines[i + 1])) {
                    List<List<String>> tableRows = new java.util.ArrayList<>();
                    tableRows.add(parseTableCells(line));
                    i += 2;
                    while (i < lines.length && isTableRow(lines[i])) {
                        tableRows.add(parseTableCells(lines[i]));
                        i++;
                    }
                    i--;
                    addTable(doc, tableRows);
                    continue;
                }

                // 空行
                if (line.trim().isEmpty()) {
                    doc.createParagraph(); // 段间距
                    continue;
                }

                // 标题
                if (line.startsWith("# ")) {
                    addHeading(doc, line.substring(2).trim(), 1);
                } else if (line.startsWith("## ")) {
                    addHeading(doc, line.substring(3).trim(), 2);
                } else if (line.startsWith("### ")) {
                    addHeading(doc, line.substring(4).trim(), 3);
                }
                // 无序列表
                else if (line.trim().startsWith("- ") || line.trim().startsWith("* ")) {
                    String content = line.trim().substring(2).trim();
                    addBulletItem(doc, content);
                }
                // 有序列表
                else if (line.trim().matches("^\\d+\\.\\s+.*")) {
                    String content = line.trim().replaceFirst("^\\d+\\.\\s+", "");
                    addNumberedItem(doc, content);
                }
                // 引用块
                else if (line.trim().startsWith("> ")) {
                    addQuote(doc, line.trim().substring(2).trim());
                }
                // 分隔线
                else if (line.trim().matches("^-{3,}$") || line.trim().matches("^\\*{3,}$")) {
                    addHorizontalRule(doc);
                }
                // 普通段落
                else {
                    addParagraph(doc, line.trim());
                }
            }

            // 如果代码块未关闭
            if (inCodeBlock && codeBuffer.length() > 0) {
                addCodeBlock(doc, codeBuffer.toString());
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();

        } catch (Exception e) {
            log.error("Markdown 转 Word 失败: {}", e.getMessage(), e);
            throw new RuntimeException("文档转换失败: " + e.getMessage(), e);
        }
    }

    /**
     * 校验字节是否为可由 Word/POI 正常读取的 OOXML 文档。
     */
    public void validateDocx(byte[] bytes) {
        if (bytes == null || bytes.length < 4) {
            throw new IllegalArgumentException("Word 文件为空或不完整");
        }
        try (XWPFDocument ignored = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            // Opening the OPC package is sufficient to validate the generated/downloaded file.
        } catch (Exception e) {
            throw new IllegalArgumentException("Word 文件格式无效: " + e.getMessage(), e);
        }
    }

    /**
     * 将 DOCX 提取为前端可安全渲染的结构化块，避免把 OOXML 压缩包误当文本显示。
     */
    public List<Map<String, Object>> extractPreviewBlocks(byte[] bytes) {
        validateDocx(bytes);
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            List<Map<String, Object>> blocks = new ArrayList<>();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = paragraph.getText();
                    if (text == null || text.isBlank()) continue;
                    Map<String, Object> block = new LinkedHashMap<>();
                    int headingLevel = headingLevel(paragraph);
                    block.put("type", headingLevel > 0 ? "heading" : "paragraph");
                    if (headingLevel > 0) block.put("level", headingLevel);
                    block.put("text", text);
                    blocks.add(block);
                } else if (element instanceof XWPFTable table) {
                    List<List<String>> rows = table.getRows().stream()
                        .map(row -> row.getTableCells().stream()
                            .map(cell -> cell.getText() == null ? "" : cell.getText())
                            .toList())
                        .toList();
                    if (!rows.isEmpty()) {
                        Map<String, Object> block = new LinkedHashMap<>();
                        block.put("type", "table");
                        block.put("rows", rows);
                        blocks.add(block);
                    }
                }
            }
            return blocks;
        } catch (Exception e) {
            throw new RuntimeException("Word 预览解析失败: " + e.getMessage(), e);
        }
    }

    private int headingLevel(XWPFParagraph paragraph) {
        String style = paragraph.getStyle();
        if (style != null) {
            Matcher matcher = Pattern.compile("(?i)(?:heading|title)[^0-9]*([1-6])?").matcher(style);
            if (matcher.find()) {
                return matcher.group(1) == null ? 1 : Integer.parseInt(matcher.group(1));
            }
        }
        int maxFontSize = paragraph.getRuns().stream()
            .filter(XWPFRun::isBold)
            .mapToInt(run -> run.getFontSize() > 0 ? run.getFontSize() : 0)
            .max().orElse(0);
        if (maxFontSize >= FONT_SIZE_TITLE) return 1;
        if (maxFontSize >= FONT_SIZE_H2) return 2;
        if (maxFontSize >= FONT_SIZE_H3) return 3;
        return 0;
    }

    private void setupPageLayout(XWPFDocument doc) {
        CTSectPr sectPr = doc.getDocument().getBody().addNewSectPr();
        CTPageSz pageSize = sectPr.addNewPgSz();
        // A4: 210mm x 297mm → twips (1mm = 56.7 twips)
        pageSize.setW(BigInteger.valueOf(11906));
        pageSize.setH(BigInteger.valueOf(16838));

        CTPageMar margin = sectPr.addNewPgMar();
        // 标准公文页边距: 上3.7cm 下3.5cm 左2.8cm 右2.6cm
        margin.setTop(BigInteger.valueOf(2098));    // 3.7cm
        margin.setBottom(BigInteger.valueOf(1984));  // 3.5cm
        margin.setLeft(BigInteger.valueOf(1588));    // 2.8cm
        margin.setRight(BigInteger.valueOf(1474));   // 2.6cm
    }

    private void addTitle(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.CENTER);
        p.setSpacingAfter(200);
        XWPFRun run = p.createRun();
        run.setText(text);
        run.setBold(true);
        run.setFontSize(FONT_SIZE_TITLE);
        run.setFontFamily(FONT_TITLE);
        run.setColor("000000");
    }

    private void addHeading(XWPFDocument doc, String text, int level) {
        XWPFParagraph p = doc.createParagraph();
        p.setSpacingBefore(160);
        p.setSpacingAfter(80);
        XWPFRun run = p.createRun();
        run.setText(cleanInlineMarkdown(text));
        run.setBold(true);
        run.setFontFamily(FONT_TITLE);
        switch (level) {
            case 1 -> { run.setFontSize(FONT_SIZE_TITLE); p.setAlignment(ParagraphAlignment.CENTER); }
            case 2 -> run.setFontSize(FONT_SIZE_H2);
            case 3 -> run.setFontSize(FONT_SIZE_H3);
        }
        run.setColor("000000");
    }

    private void addParagraph(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.BOTH);
        p.setIndentationFirstLine(480); // 首行缩进2字符
        setLineSpacing(p, 360); // 1.5倍行距 (360 = 1.5 * 240)
        addFormattedRuns(p, text);
    }

    private void addBulletItem(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setIndentationLeft(480);
        setLineSpacing(p, 360);
        XWPFRun bullet = p.createRun();
        bullet.setText("● ");
        bullet.setFontSize(FONT_SIZE_BODY);
        bullet.setFontFamily(FONT_BODY);
        addFormattedRuns(p, text);
    }

    private void addNumberedItem(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setIndentationLeft(480);
        setLineSpacing(p, 360);
        addFormattedRuns(p, text);
    }

    private void addQuote(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setIndentationLeft(600);
        p.setBorderLeft(Borders.SINGLE);
        setLineSpacing(p, 360);
        XWPFRun run = p.createRun();
        run.setText(cleanInlineMarkdown(text));
        run.setFontSize(FONT_SIZE_BODY);
        run.setFontFamily(FONT_BODY);
        run.setItalic(true);
        run.setColor("666666");
    }

    private void addCodeBlock(XWPFDocument doc, String code) {
        XWPFParagraph p = doc.createParagraph();
        p.setIndentationLeft(300);
        // 设置段落背景色通过 shading
        CTShd shd = p.getCTP().addNewPPr().addNewShd();
        shd.setVal(STShd.CLEAR);
        shd.setFill("F5F5F5");
        XWPFRun run = p.createRun();
        // 代码块中保留换行
        String[] codeLines = code.split("\n");
        for (int i = 0; i < codeLines.length; i++) {
            run.setText(codeLines[i]);
            if (i < codeLines.length - 1) {
                run.addBreak();
            }
        }
        run.setFontSize(FONT_SIZE_CODE);
        run.setFontFamily(FONT_CODE);
        run.setColor("333333");
    }

    private void addHorizontalRule(XWPFDocument doc) {
        XWPFParagraph p = doc.createParagraph();
        p.setBorderBottom(Borders.SINGLE);
        p.setSpacingAfter(120);
    }

    private boolean isTableRow(String line) {
        String trimmed = line == null ? "" : line.trim();
        return trimmed.contains("|") && trimmed.indexOf('|') != trimmed.lastIndexOf('|');
    }

    private boolean isTableSeparatorRow(String line) {
        String trimmed = line == null ? "" : line.trim();
        if (!isTableRow(trimmed)) return false;
        String normalized = trimmed.replace("|", "")
            .replace(":", "")
            .replace("-", "")
            .trim();
        return normalized.isEmpty() && trimmed.contains("-");
    }

    private List<String> parseTableCells(String line) {
        String trimmed = line == null ? "" : line.trim();
        if (trimmed.startsWith("|")) trimmed = trimmed.substring(1);
        if (trimmed.endsWith("|")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        return java.util.Arrays.stream(trimmed.split("\\|", -1))
            .map(String::trim)
            .map(this::cleanInlineMarkdown)
            .toList();
    }

    private void addTable(XWPFDocument doc, List<List<String>> rows) {
        if (rows == null || rows.isEmpty()) return;
        int cols = rows.stream().mapToInt(List::size).max().orElse(1);
        XWPFTable table = doc.createTable(rows.size(), cols);
        table.setWidth("100%");
        table.setTableAlignment(TableRowAlign.CENTER);

        for (int r = 0; r < rows.size(); r++) {
            XWPFTableRow row = table.getRow(r);
            List<String> sourceCells = rows.get(r);
            for (int c = 0; c < cols; c++) {
                XWPFTableCell cell = row.getCell(c);
                String text = c < sourceCells.size() ? sourceCells.get(c) : "";
                styleTableCell(cell, r == 0);
                XWPFParagraph p = cell.getParagraphs().isEmpty()
                    ? cell.addParagraph()
                    : cell.getParagraphs().get(0);
                p.setAlignment(ParagraphAlignment.CENTER);
                setLineSpacing(p, 300);
                XWPFRun run = p.createRun();
                run.setText(text);
                run.setFontFamily(FONT_BODY);
                run.setFontSize(FONT_SIZE_BODY);
                run.setBold(r == 0);
            }
        }
    }

    private void styleTableCell(XWPFTableCell cell, boolean header) {
        cell.setVerticalAlignment(XWPFTableCell.XWPFVertAlign.CENTER);
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTShd shd = tcPr.isSetShd() ? tcPr.getShd() : tcPr.addNewShd();
        shd.setVal(STShd.CLEAR);
        shd.setFill(header ? "EDEDED" : "FFFFFF");
    }

    /**
     * 解析 Markdown 内联格式 (**bold**, *italic*, `code`) 并生成多个 Run
     */
    private void addFormattedRuns(XWPFParagraph p, String text) {
        String cleaned = text;
        // 匹配 **bold**, *italic*, `code`
        Pattern pattern = Pattern.compile("(\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|`(.+?)`)");
        Matcher matcher = pattern.matcher(cleaned);

        int lastEnd = 0;
        while (matcher.find()) {
            // 匹配前的普通文本
            if (matcher.start() > lastEnd) {
                XWPFRun run = p.createRun();
                run.setText(cleaned.substring(lastEnd, matcher.start()));
                run.setFontSize(FONT_SIZE_BODY);
                run.setFontFamily(FONT_BODY);
            }

            if (matcher.group(2) != null) {
                // **bold**
                XWPFRun run = p.createRun();
                run.setText(matcher.group(2));
                run.setBold(true);
                run.setFontSize(FONT_SIZE_BODY);
                run.setFontFamily(FONT_BODY);
            } else if (matcher.group(3) != null) {
                // *italic*
                XWPFRun run = p.createRun();
                run.setText(matcher.group(3));
                run.setItalic(true);
                run.setFontSize(FONT_SIZE_BODY);
                run.setFontFamily(FONT_BODY);
            } else if (matcher.group(4) != null) {
                // `code`
                XWPFRun run = p.createRun();
                run.setText(matcher.group(4));
                run.setFontSize(FONT_SIZE_CODE);
                run.setFontFamily(FONT_CODE);
                run.setColor("C7254E");
            }
            lastEnd = matcher.end();
        }

        // 剩余文本
        if (lastEnd < cleaned.length()) {
            XWPFRun run = p.createRun();
            run.setText(cleaned.substring(lastEnd));
            run.setFontSize(FONT_SIZE_BODY);
            run.setFontFamily(FONT_BODY);
        }
    }

    private String cleanInlineMarkdown(String text) {
        return text.replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                   .replaceAll("\\*(.+?)\\*", "$1")
                   .replaceAll("`(.+?)`", "$1");
    }

    private void setLineSpacing(XWPFParagraph p, int twips) {
        CTPPr ppr = p.getCTP().getPPr();
        if (ppr == null) ppr = p.getCTP().addNewPPr();
        CTSpacing spacing = ppr.getSpacing();
        if (spacing == null) spacing = ppr.addNewSpacing();
        spacing.setLine(BigInteger.valueOf(twips));
        spacing.setLineRule(STLineSpacingRule.AUTO);
    }
}
