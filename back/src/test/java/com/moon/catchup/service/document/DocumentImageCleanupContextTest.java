package com.moon.catchup.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/** 같은 검증 JVM의 폐기용 DB를 유지하고 Spring 컨텍스트를 닫은 뒤 새 기동 스케줄러를 검증한다. */
@SpringBootTest(properties = {"catchup.documents.enabled=true", "catchup.test.legacy=false"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class DocumentImageCleanupContextTest {
    @Autowired private ConfigurableApplicationContext context;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private DocumentImages documentImages;
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;
    private ConfigurableApplicationContext originalContext;
    private final UUID assetId = UUID.randomUUID();
    private final String key = "document-images/1/" + this.assetId;

    /** 첫 컨텍스트에서 업로드 실패 후 보상 삭제도 실패하도록 하여 예약만 남긴다. */
    @BeforeAll
    public void leavePendingReservation() throws IOException {
        this.originalContext = this.context;
        doThrow(new IOException("Interrupted upload")).when(this.sourceAttachmentStorage)
                .put(eq(this.key), eq("image/png"), anyLong(), any());
        doThrow(new IllegalStateException("Interrupted cleanup")).when(this.sourceAttachmentStorage).delete(this.key);
        assertThatThrownBy(() -> this.transactionTemplate.executeWithoutResult(status ->
                this.documentImages.write(1L, this.assetId, "test.png", "image/png", new byte[]{1})))
                .isInstanceOf(ApiException.class);
        verify(this.sourceAttachmentStorage).delete(this.key);
        assertThat(this.pendingCount()).isOne();
    }

    /** 두 번째 컨텍스트의 자동 기동 작업이 직전 컨텍스트에서 확정된 예약을 처리한다. */
    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
    public void reconcilesOnNewContextStartup() {
        assertThat(this.originalContext.isActive()).isFalse();
        assertThat(this.context).isNotSameAs(this.originalContext);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(this.pendingCount()).isZero());
        verify(this.sourceAttachmentStorage).delete(this.key);
    }

    private Integer pendingCount() {
        return this.jdbcTemplate.queryForObject("SELECT count(*) FROM document_image_cleanup WHERE object_key = ?",
                Integer.class, this.key);
    }
}
