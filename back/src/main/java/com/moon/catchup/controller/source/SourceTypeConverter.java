package com.moon.catchup.controller.source;

import com.moon.catchup.domain.source.SourceType;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/** 소스 필터의 이전 문체 유형 코드를 레퍼런스로 변환한다. */
@Component
public class SourceTypeConverter implements Converter<String, SourceType> {
    /**
     * 앞뒤 공백을 제거하고 등록과 같은 유형 코드를 허용한다.
     *
     * @param value 필터 문자열
     * @return 빈 필터이면 null, 그 외에는 조회할 유형
     * @throws IllegalArgumentException 지원하지 않는 유형인 경우
     */
    @Override
    public SourceType convert(String value) {
        if (value.isBlank()) {
            return null;
        }
        SourceType type = SourceType.fromRequest(value.strip());
        if (type == null) {
            throw new IllegalArgumentException("Unknown source type");
        }
        return type;
    }
}
