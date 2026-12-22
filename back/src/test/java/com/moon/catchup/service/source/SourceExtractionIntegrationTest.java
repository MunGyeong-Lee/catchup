package com.moon.catchup.service.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.source.SourceExtractionVo;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/** 검토 시 전체 소유자 범위와 원본 미저장을 실제 DB에서 확인한다. */
@SpringBootTest
@Transactional
public class SourceExtractionIntegrationTest {
    @Autowired private SourceExtractionService sourceExtractionService;
    @Autowired private SourceService sourceService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private AiParagraphGenerationProvider provider;
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;

    /** 첫 페이지 밖의 소스를 포함하되 다른 계정이나 본문은 노출하지 않는다. */
    @Test
    public void comparesOnlyOwnSourcesWithoutPersistingReview() throws IOException {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO catchup_users(user_id) VALUES (?), (?)", owner, other);
        CurrentUser.runAs(other, () -> this.sourceService.register("OTHER_TEXT", "타인", Map.of("content", "타인")));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", output);
        MockMultipartFile file = new MockMultipartFile("file", "sample.png", "image/png", output.toByteArray());
        when(this.provider.extractSources(anyList(), anyMap())).thenReturn("""
                {"candidates":[{"sourceType":"OTHER_TEXT","sourceName":"후보","content":"봉사","evidence":"봉사"}]}
                """).thenThrow(new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT));
        CurrentUser.runAs(owner, () -> {
            for (int index = 0; index < 12; index++) {
                this.sourceService.register("OTHER_TEXT", "본인" + index, Map.of("content", "개인 본문"));
            }
            SourceExtractionVo result = this.sourceExtractionService.extract(file);
            assertThat(result.getCandidates()).singleElement().satisfies(row -> assertThat(row.get("evidence")).isEqualTo("봉사"));
            assertThat(result.getExisting()).hasSize(12).allSatisfy(row -> {
                assertThat(row.get("sourceName")).startsWith("본인");
                assertThat(row).containsOnlyKeys("sourceType", "sourceName");
            });
            assertThatThrownBy(() -> this.sourceExtractionService.extract(file))
                    .hasMessage(ErrorCode.AI_GENERATION_USAGE_LIMIT.name());
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM sources WHERE owner_id = ?",
                    Integer.class, owner)).isEqualTo(12);
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM upload_attempts WHERE owner_id = ?",
                    Integer.class, owner)).isZero();
        });
        verify(this.provider, times(2)).extractSources(anyList(), anyMap());
        verifyNoInteractions(this.sourceAttachmentStorage);
    }
}
