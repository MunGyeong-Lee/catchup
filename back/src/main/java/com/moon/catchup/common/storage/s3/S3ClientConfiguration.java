package com.moon.catchup.common.storage.s3;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** 공통 S3 클라이언트의 리전과 API 호출 제한 시간을 구성한다. */
@Configuration(proxyBeanMethods = false)
public class S3ClientConfiguration {

    /**
     * Spring 설정에서 읽은 AWS 프로필을 S3 클라이언트에 전달한다.
     * @param region 첨부파일 저장 리전
     * @param profileName 사용할 AWS 프로필 이름. 비어 있으면 SDK 기본 선택을 유지한다.
     * @return Spring 종료 시 닫는 S3 클라이언트
     */
    @Bean(destroyMethod = "close")
    public S3Client s3Client(@Value("${catchup.attachments.region}") String region,
                             @Value("${AWS_PROFILE:}") String profileName) {
        return S3Client.builder().region(Region.of(region))
                .overrideConfiguration(configuration -> {
                    configuration.apiCallTimeout(Duration.ofSeconds(60))
                            .apiCallAttemptTimeout(Duration.ofSeconds(20));
                    if (!profileName.isBlank()) {
                        configuration.defaultProfileName(profileName);
                    }
                })
                .build();
    }
}
