package com.moon.catchup.service.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFSubsetter;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.xmlbeans.XmlCursor;

/**
 * Word 글꼴 테이블과 난독화한 Noto Sans KR 글꼴을 문서 내부에 연결한다.
 * <p>서버의 Regular 한 벌을 등록하고 굵기와 기울임은 문단의 각 서식 구간에 유지한다.
 */
public final class DocxEmbeddedFont {
    private static final String RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String FONT_TABLE_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.fontTable+xml";
    private static final String FONT_TYPE = "application/vnd.openxmlformats-officedocument.obfuscatedFont";

    /** 문서마다 독립적으로 글꼴을 생성한다. */
    private DocxEmbeddedFont() {
    }

    /**
     * 표와 링크를 포함한 최종 본문에서 사용할 글자를 모으고 이미지 전용 문서는 건너뛴다.
     * @param document 모든 출력 페이지를 기록한 새 문서
     * @param source 배치 계산이 끝난 문서 전용 글꼴. 포함 후에는 재사용하지 않는다.
     * @throws IOException 글꼴 읽기 또는 패키지 기록 실패
     * @throws InvalidFormatException 문서 내부 경로가 잘못된 경우
     */
    public static void embed(XWPFDocument document, TrueTypeFont source) throws IOException, InvalidFormatException {
        Set<Integer> characters;
        try (XmlCursor cursor = document.getDocument().getBody().newCursor()) {
            characters = cursor.getTextValue().codePoints().boxed().collect(Collectors.toSet());
        }
        if (characters.isEmpty()) return;
        characters.add((int) ' ');
        byte[] font;
        CmapLookup cmap = source.getUnicodeCmapLookup();
        characters.removeIf(code -> cmap.getGlyphId(code) == 0);
        // FontBox의 cmap 형식 4는 BMP 전용이며 16비트 길이에 머리말과 종료 구간까지 들어가야 한다.
        boolean subsetted = 16L + 8L * (characters.size() + 1) <= 0xffff
                && characters.stream().allMatch(Character::isBmpCodePoint);
        if (subsetted) {
            font = subset(source, characters);
        } else {
            try (InputStream original = source.getOriginalData()) {
                font = original.readAllBytes();
            }
        }
        String key = UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        byte[] mask = HexFormat.of().parseHex(key.replace("-", ""));
        // ECMA-376 글꼴 키의 마지막 바이트부터 두 번 반복해 처음 32바이트에 적용한다.
        for (int index = 0; index < 32; index++) {
            font[index] ^= mask[15 - index % 16];
        }
        PackagePart table = document.getPackage().createPart(
                PackagingURIHelper.createPartName("/word/fontTable.xml"), FONT_TABLE_TYPE);
        PackagePart data = document.getPackage().createPart(
                PackagingURIHelper.createPartName("/word/fonts/NotoSansKR.odttf"), FONT_TYPE);
        document.getPackagePart().addRelationship(table.getPartName(), TargetMode.INTERNAL, RELATIONS + "/fontTable");
        String id = table.addRelationship(data.getPartName(), TargetMode.INTERNAL, RELATIONS + "/font").getId();
        try (OutputStream output = data.getOutputStream()) {
            output.write(font);
        }
        String xml = """
                <w:fonts xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="%s">
                  <w:font w:name="%s">
                    <w:family w:val="swiss"/>
                    <w:embedRegular r:id="%s" w:fontKey="{%s}" w:subsetted="%s"/>
                  </w:font>
                </w:fonts>
                """.formatted(RELATIONS, DocumentRenderingSettings.KOREAN_FONT_FAMILY, id, key, subsetted);
        try (OutputStream output = table.getOutputStream()) {
            output.write(xml.getBytes(StandardCharsets.UTF_8));
        }
        document.getSettings().getCTSettings().addNewEmbedTrueTypeFonts();
        if (subsetted) document.getSettings().getCTSettings().addNewSaveSubsetFonts();
    }

    /**
     * 원본 글리프 번호에 의존하는 레이아웃 표를 제외하고 유니코드 매핑과 글꼴 이름을 보존한다.
     * @param font 이번 출력에만 사용하는 글꼴 사본
     * @param characters 문서의 유니코드 코드 포인트
     * @return 사용한 글리프와 복합 글리프의 구성 요소를 포함한 TTF
     * @throws IOException 글꼴을 읽거나 서브셋을 기록할 수 없는 경우
     */
    private static byte[] subset(TrueTypeFont font, Set<Integer> characters) throws IOException {
        // FontBox 3.0.8의 OS/2 작성기는 버전 0의 78바이트 필드만 기록한다.
        font.getOS2Windows().setVersion(0);
        TTFSubsetter subset = new TTFSubsetter(font, List.of("name", "cmap", "OS/2", "post", "prep", "gasp"));
        subset.addAll(characters);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        subset.writeToStream(bytes);
        return bytes.toByteArray();
    }
}
