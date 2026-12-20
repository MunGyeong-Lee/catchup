package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 가이드에 귀속되는 레퍼런스의 원본과 페이지별 분석 이미지를 보관한다.
 *
 * <p>첨부별 UUID는 불변 버전이다. 교체 시 기존 행을 삭제하고 새 행을 생성한다.
 */
@Entity
@Table(name = "portfolio_references")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PortfolioReferenceEntity extends BaseEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "reference_id")
    private UUID referenceId;

    @Column(name = "guid_id", nullable = false)
    private long guidId;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    @Column(name = "byte_size", nullable = false)
    private int byteSize;

    @Column(name = "original", nullable = false)
    private byte[] original;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "analysis_images", nullable = false, columnDefinition = "text[]")
    private String[] analysisImages;

    /**
     * 검증한 원본과 축소본을 같은 행에 저장한다.
     * @param guidId 포트폴리오 가이드 식별자
     * @param fileName 경로가 없는 파일명
     * @param contentType 확인한 원본 MIME 형식
     * @param original 원본 바이트
     * @param imageList 분석용 JPEG 데이터 URL 목록
     */
    public PortfolioReferenceEntity(long guidId, String fileName, String contentType, byte[] original,
                                    List<String> imageList) {
        this.guidId = guidId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.byteSize = original.length;
        this.original = original.clone();
        this.analysisImages = imageList.toArray(String[]::new);
    }

    /**
     * 원본 파일을 방어적으로 복사한다.
     * @return 원본 바이트 사본
     */
    public byte[] getOriginal() {
        return this.original.clone();
    }

    /**
     * 분석할 페이지를 순서대로 복사한다.
     * @return JPEG 데이터 URL 배열 사본
     */
    public String[] getAnalysisImages() {
        return this.analysisImages.clone();
    }
}
