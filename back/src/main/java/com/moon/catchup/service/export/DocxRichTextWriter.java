package com.moon.catchup.service.export;

import java.math.BigInteger;
import java.util.Map;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentParagraphVo;
import com.moon.catchup.domain.export.DocumentParagraphVo.RunVo;
import lombok.RequiredArgsConstructor;
import org.apache.poi.xwpf.usermodel.LineSpacingRule;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;

/** PDF 측정 좌표 위에 편집할 수 있는 Word 문단과 부분 서식, 구분선을 작성한다. */
@RequiredArgsConstructor
public final class DocxRichTextWriter implements RichTextLayout.Painter {
    private final XWPFDocument document;
    private final DocumentBlockBoundsVo bounds;
    private String cardFill;

    /** {@inheritDoc} */
    @Override
    public void paragraph(DocumentParagraphVo input, float left, float top, float width, float height) {
        XWPFParagraph paragraph = this.document.createParagraph();
        DocxDocumentExportRenderer.positionParagraph(paragraph, this.bounds.getLeft() + left,
                this.bounds.getTop() + top, width, height);
        paragraph.setAlignment(switch (input.getAlign()) {
            case "RIGHT" -> ParagraphAlignment.RIGHT;
            case "CENTER" -> ParagraphAlignment.CENTER;
            case "JUSTIFY" -> ParagraphAlignment.BOTH;
            default -> ParagraphAlignment.LEFT;
        });
        paragraph.setIndentationLeft(Math.round(input.getIndent() * 20));
        paragraph.setSpacingBetween(input.getLineHeight(), LineSpacingRule.AUTO);
        if (this.cardFill != null) {
            paragraph.getCTP().getPPr().addNewShd().setFill(this.cardFill);
        }
        for (RunVo run : input.getRunList()) {
            String address = run.getHref() == null ? null : DocumentLinks.getTarget(run.getHref());
            XWPFRun wordRun = address == null ? paragraph.createRun() : paragraph.createHyperlinkRun(address);
            wordRun.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY);
            wordRun.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY, XWPFRun.FontCharRange.eastAsia);
            wordRun.setFontSize(run.getSize());
            wordRun.setBold(run.isBold());
            wordRun.setItalic(run.isItalic());
            wordRun.setColor(run.getColor());
            wordRun.setCharacterSpacing(Math.round(run.getSpacing() * 20));
            wordRun.setStrikeThrough(run.isStrike());
            if (run.isUnderline()) {
                wordRun.setUnderline(UnderlinePatterns.SINGLE);
            }
            if (run.getHighlight() != null) {
                wordRun.getCTR().getRPr().addNewShd().setFill(run.getHighlight());
            }
            String[] lines = run.getText().split("\n", -1);
            for (int index = 0; index < lines.length; index++) {
                if (index > 0) {
                    wordRun.addBreak();
                }
                wordRun.setText(lines[index]);
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    public void divider(Map<?, ?> item, float top, float width, float thickness) {
        XWPFParagraph paragraph = this.document.createParagraph();
        DocxDocumentExportRenderer.positionParagraph(paragraph, this.bounds.getLeft(),
                this.bounds.getTop() + top, width, thickness);
        paragraph.setSpacingBetween(1, LineSpacingRule.EXACT);
        CTBorder border = paragraph.getCTP().getPPr().addNewPBdr().addNewTop();
        String type = item.get("style") instanceof String value ? value : "SOLID";
        border.setVal(switch (type) {
            case "DOTTED" -> STBorder.DOTTED;
            case "DASHED" -> STBorder.DASHED;
            case "DOUBLE" -> STBorder.DOUBLE;
            default -> STBorder.SINGLE;
        });
        border.setSz(BigInteger.valueOf(Math.round(thickness * 8)));
        border.setColor(item.get("color") instanceof String color && color.startsWith("#")
                ? color.substring(1) : "000000");
    }

    /** {@inheritDoc} */
    @Override
    public void card(String color, float top, float width, float height, float radius) {
        this.cardFill = color.matches("#[0-9a-fA-F]{6}") ? color.substring(1) : null;
    }

    /** {@inheritDoc} */
    @Override
    public void endCard() {
        this.cardFill = null;
    }
}
