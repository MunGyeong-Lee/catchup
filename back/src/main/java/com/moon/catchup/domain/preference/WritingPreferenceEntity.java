package com.moon.catchup.domain.preference;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.template.TemplateDocumentType;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 계정별 지침과 템플릿 ID, 즐겨찾기 ID별 레퍼런스 세대를 저장한다. */
@Entity
@Table(name = "writing_preferences")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WritingPreferenceEntity {
    @Id
    private UUID userId;
    private UUID revision;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> instructions;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<TemplateDocumentType, Long> templates;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<Long, String> favorites;
}
