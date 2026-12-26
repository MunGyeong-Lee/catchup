package com.moon.catchup.service.source;

import java.net.URI;
import java.time.format.DateTimeParseException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.source.SourceDateFormat;
import com.moon.catchup.domain.source.SourceDetailsVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceSummaryVo;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.source.CareerPeriodVo;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 소스 등록 규칙과 소스 목록 조회를 담당한다. */
@Service
@RequiredArgsConstructor
public class SourceServiceImpl implements SourceService {

    private static final Map<String, String> ORDER_PROPERTIES =
            Map.of("createdAt", "createdAt", "sourceId", "id", "sourceType", "type", "name", "name");

    private final SourceRepository sourceRepository;
    private final SourceAttachmentRepository sourceAttachmentRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 소스를 등록하고 DB가 발급한 식별자를 반환한다.
     *
     * <p>저장 트랜잭션에서 {@link #validate}를 호출하며 입력 검증에 실패하면 저장소를 호출하지 않는다.
     *
     * <p>레퍼런스는 저장 커밋 후 비동기로 분석하며 실패해도 원본은 유지한다.
     * @param sourceType 요청 소스 유형 코드
     * @param name 요청의 공통 소스 이름
     * @param details 유형별 상세 입력
     * @return 저장된 소스 식별자
     * @throws ApiException 소스 입력이 유효하지 않은 경우
     */
    @Override
    @Transactional
    public long register(String sourceType, Object name, Map<String, Object> details) {
        return insert(validate(sourceType, name, details));
    }

    /**
     * 소스 입력을 검증해 정규화한 상세 값 객체를 반환한다.
     *
     * <p>유형, 공통 이름, 상세 객체, 허용되지 않은 필드, 필드 형식, 필수 값, 유형별 값 규칙의
     * 순서로 확인한다. 형식은 필드 이름 오름차순으로, 필수 값은 {@link SourceType}에 선언된 순서로
     * 검사한다. 문자열의 앞뒤 공백은 제거하고 빈 상세 값은 생략한다.
     * 레퍼런스는 본문 또는 첨부가 필요하며 이전 문체 요청은 문체 범위로 저장한다.
     * 지원회사의 직무, 회사·공고 메모, 인재상, 직무 기술서는 선택 문자열이다.
     * 동일한 규칙을 첨부 포함 여부와 관계없이 적용한다.
     * 첫 실패에서 필드 오류 한 건을 던지므로 요청 객체의 키 순서는 결과에 영향을 주지 않는다.
     *
     * @param sourceType 요청 소스 유형 코드
     * @param name 요청의 공통 소스 이름
     * @param details 사용자가 보낸 유형별 필드와 값
     * @return 검증한 소스 상세 값 객체
     * @throws ApiException 처음 위반한 입력 규칙이 있는 경우
     */
    public SourceDetailsVo validate(String sourceType, Object name, Map<String, Object> details) {
        return validate(sourceType, name, details, false);
    }

    /**
     * 저장 후 유지하거나 추가할 첨부를 고려해 소스 입력을 검증한다.
     * <p>사용자가 작성하는 GUIDE는 이름과 본문을 모두 요구하고 첨부를 허용하지 않는다.
     *
     * @param sourceType 요청 유형
     * @param name 공통 이름
     * @param details 유형별 입력
     * @param hasAttachments 저장 후 첨부 유무
     * @return 정규화한 상세 값
     * @throws ApiException 본문과 첨부가 모두 없거나 입력이 유효하지 않은 경우
     */
    public SourceDetailsVo validate(String sourceType, Object name, Map<String, Object> details, boolean hasAttachments) {
        SourceType type = SourceType.fromRequest(sourceType);
        if (type == null) {
            Map<String, String> fieldErrors = Map.of("sourceType", "소스 유형을 선택해 주세요.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }
        if (name == null || name instanceof String text && text.isBlank()) {
            Map<String, String> fieldErrors = Map.of("name", "필수 입력 항목입니다.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }
        if (!(name instanceof String sourceName)) {
            Map<String, String> fieldErrors = Map.of("name", "입력 형식을 확인해 주세요.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }
        if (type == SourceType.GUIDE && hasAttachments) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("attachments", "가이드에는 파일을 첨부할 수 없습니다."));
        }
        if (details == null) {
            Map<String, String> fieldErrors = Map.of("details", "소스 내용을 입력해 주세요.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }

        if (details.keySet().stream().anyMatch(field -> field == null || !type.acceptsField(field))) {
            Map<String, String> fieldErrors = Map.of("details", "선택한 소스 유형에 해당하는 항목만 입력해 주세요.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }

        Map<String, Object> normalizedDetails = new HashMap<>();
        for (String field : details.keySet().stream().sorted().toList()) {
            Object value = details.get(field);
            if (field.equals("referenceScopes")) {
                continue;
            }
            if (field.equals("ongoing") && value instanceof Boolean) {
                normalizedDetails.put(field, value);
            } else if (!field.equals("ongoing") && value instanceof String text) {
                if (!text.isBlank()) {
                    normalizedDetails.put(field, text.strip());
                }
            } else if (isDateField(field)
                    && (value instanceof YearMonth || value instanceof LocalDate)) {
                normalizedDetails.put(field, value);
            } else if (value != null) {
                Map<String, String> fieldErrors = Map.of(detailErrorField(field), "입력 형식을 확인해 주세요.");
                throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
            }
        }
        for (String field : type.getRequiredFields()) {
            if (!normalizedDetails.containsKey(field)) {
                Map<String, String> fieldErrors = Map.of(detailErrorField(field), "필수 입력 항목입니다.");
                throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
            }
        }

        if (type == SourceType.REFERENCE) {
            if (!hasAttachments && !normalizedDetails.containsKey("content")) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("content", "본문 또는 첨부 파일을 입력해 주세요."));
            }
            normalizedDetails.put("referenceScopes", validateScopes(sourceType, details.get("referenceScopes")));
        }
        validateDetails(type, normalizedDetails);
        return SourceDetailsVo.fromValidated(type, sourceName.strip(), normalizedDetails);
    }

    /**
     * 상세 필드가 등록 바인딩에서 날짜 또는 연월로 변환되는지 확인한다.
     *
     * @param field 상세 입력의 필드 이름
     * @return 날짜 또는 연월 필드이면 true
     */
    private static boolean isDateField(String field) {
        return switch (field) {
            case "startMonth", "endMonth", "issuedOn", "expiresOn" -> true;
            default -> false;
        };
    }

    /**
     * 내부 상세 입력의 이름을 등록·수정 응답에 사용하는 오류 키로 변환한다.
     *
     * @param field 상세 입력의 필드 이름
     * @return HTTP 필드 오류에 사용할 키
     */
    private static String detailErrorField(String field) {
        return field.equals("name") ? "certificateName" : field;
    }

    /**
     * 검증된 입력을 저장하고 데이터베이스가 발급한 식별자를 반환한다.
     *
     * @param details 유형별 상세 입력
     * @return 저장된 소스 식별자
     */
    public long insert(SourceDetailsVo details) {
        SourceEntity source = this.sourceRepository.insert(details);
        if (details.getType() == SourceType.REFERENCE) {
            ReferenceAnalysisWorker.schedule(source, true, this.applicationEventPublisher);
        }
        return source.getId();
    }

    /**
     * 수정·삭제 전 소스를 잠그며 이미 삭제된 소스의 변경을 차단한다.
     *
     * @param id 소스 식별자
     * @return 잠근 소스
     * @throws ApiException 소스가 존재하지 않는 경우
     */
    public SourceEntity lock(long id) {
        return this.sourceRepository.find(id, true).orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
    }

    /**
     * 첨부 업로드나 기존 데이터 변경 전에 소스를 잠그고 문서 연결을 확인한다.
     * <p>같은 유형의 내용 수정은 허용한다. 유형 변경은 모든 문서에서 연결을 해제한 뒤에만 가능하다.
     *
     * @param id 소스 식별자
     * @param requestedType 검증한 요청 유형
     * @throws ApiException 소스가 없거나 문서에 연결된 소스의 유형을 변경하는 경우
     */
    public void lockForUpdate(long id, SourceType requestedType) {
        SourceEntity source = this.lock(id);
        if (source.getType() != requestedType && this.sourceRepository.existsDocumentLink(id)) {
            throw new ApiException(ErrorCode.SOURCE_TYPE_IN_USE);
        }
    }

    /**
     * 잠근 소스와 첨부를 수정하고 실제 변경이 있으면 같은 트랜잭션에서 수정 시각을 기록한다.
     *
     * <p>요청 유형과 상세 전체를 저장하면서 소스 식별자와 최초 등록 시각을 유지한다.
     * 잠금을 획득한 시점의 첨부 중 목록에 없는 항목을 제거하고 원본의 삭제는 커밋 후에 요청한다.
     * 유지 목록이 비어 있으면 기존 첨부를 모두 제거한다.
     * 소스 필드와 첨부가 그대로면 수정 시각을 보존한다.
     * 레퍼런스 본문·범위 또는 첨부 변경 시 기존 작업을 무효화하고 커밋 후 분석한다.
     *
     * @param id 소스 식별자
     * @param details 유형별 상세 입력
     * @param attachmentIdList 유지할 기존 첨부파일 식별자 목록
     * @param addingAttachments 같은 트랜잭션에서 새 첨부를 저장하는지 여부
     * @throws ApiException 유지 목록에 중복 식별자나 해당 소스에 속하지 않는 식별자가 있는 경우
     */
    public void modify(long id, SourceDetailsVo details, List<UUID> attachmentIdList, boolean addingAttachments) {
        Set<UUID> retainedIds = new HashSet<>(attachmentIdList);
        if (retainedIds.size() != attachmentIdList.size()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("attachmentIds", "첨부 파일 식별자가 중복됐어요."));
        }
        Set<UUID> currentIds = this.sourceAttachmentRepository.getAttachmentIds(id);
        if (!currentIds.containsAll(retainedIds)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("attachmentIds", "이 소스에 존재하는 첨부 파일만 유지할 수 있어요."));
        }
        if (details.getType() == SourceType.REFERENCE && !retainedIds.isEmpty()) {
            this.sourceAttachmentRepository.getAttachments(id).stream()
                    .filter(file -> retainedIds.contains(file.getId()))
                    .forEach(file -> validateReferenceFile(file.getContentType()));
        }
        List<String> removedKeys = new ArrayList<>();
        for (UUID attachmentId : currentIds) {
            if (!retainedIds.contains(attachmentId)) {
                this.sourceAttachmentRepository.remove(id, attachmentId).ifPresent(removedKeys::add);
            }
        }
        if (details.getType() == SourceType.REFERENCE && CurrentUser.id() != null) {
            SourceEntity source = this.sourceRepository.findById(id).orElseThrow();
            SourceDetailsVo previous = SourceDetailsVo.from(source);
            if (addingAttachments || !removedKeys.isEmpty() || previous.getType() != SourceType.REFERENCE
                    || !Objects.equals(previous.getFields().get("content"), details.getFields().get("content"))
                    || !Set.copyOf(previous.getReferenceScopes()).equals(Set.copyOf(details.getReferenceScopes()))) {
                ReferenceAnalysisWorker.schedule(source, true, this.applicationEventPublisher);
            }
        }
        boolean sourceChanged = this.sourceRepository.update(id, details);
        if (sourceChanged || addingAttachments || !removedKeys.isEmpty()) {
            this.sourceRepository.updateTimestamp(id);
        }
        if (!removedKeys.isEmpty()) this.applicationEventPublisher.publishEvent(new SourceAttachmentCleanup.Removed(removedKeys));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<SourceSummaryVo> list(int pageNumber, int pageSize, String orderBy) {
        return list(pageNumber, pageSize, orderBy, null);
    }

    /**
     * {@inheritDoc}
     *
     * <p>현재 페이지의 첨부 유무는 같은 읽기 트랜잭션에서 일괄 조회한다.
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<SourceSummaryVo> list(int pageNumber, int pageSize, String orderBy, SourceType sourceType) {
        if (pageNumber < 1) {
            Map<String, String> fieldErrors = Map.of("page_number", "페이지 번호는 1 이상이어야 합니다.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }
        if (pageSize < 1 || pageSize > 100) {
            Map<String, String> fieldErrors = Map.of("page_size", "페이지 크기는 1~100이어야 합니다.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }
        PageRequest pageRequest = PageRequest.of(pageNumber - 1, pageSize, parseSort(orderBy));
        if (pageRequest.getOffset() > Integer.MAX_VALUE) {
            long totalElements = sourceType == null ? this.sourceRepository.count()
                    : this.sourceRepository.countByType(sourceType);
            return new PageImpl<>(List.of(), pageRequest, totalElements);
        }
        Page<SourceEntity> sourcePage = sourceType == null ? this.sourceRepository.findAll(pageRequest)
                : this.sourceRepository.findByType(sourceType, pageRequest);
        Set<Long> sourceIdsWithAttachments = sourcePage.isEmpty() ? Set.of()
                : this.sourceAttachmentRepository.findSourceIdsWithAttachments(
                        sourcePage.getContent().stream().map(SourceEntity::getId).toList());
        return sourcePage.map(source -> SourceSummaryVo.from(source, sourceIdsWithAttachments.contains(source.getId())));
    }

    /**
     * 공개된 정렬 조건을 JPA 속성으로 변환하고 기본 동률 순서를 추가한다.
     *
     * @param orderBy 쉼표로 연결한 property:direction 조건 또는 생략 시 null
     * @return 요청 방향과 안정적인 동률 순서를 포함한 정렬
     * @throws ApiException 조건 형식이나 속성이 유효하지 않거나 속성을 반복한 경우
     */
    private static Sort parseSort(String orderBy) {
        Map<String, Sort.Direction> directions = new LinkedHashMap<>();
        if (orderBy != null) {
            for (String condition : orderBy.split(",", -1)) {
                String[] parts = condition.split(":", -1);
                String property = parts.length == 2 ? ORDER_PROPERTIES.get(parts[0]) : null;
                if (property == null || !Set.of("ASC", "DESC").contains(parts[1])
                        || directions.putIfAbsent(property, Sort.Direction.valueOf(parts[1])) != null) {
                    Map<String, String> fieldErrors = Map.of("order_by", "정렬 속성과 방향을 확인해 주세요.");
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
                }
            }
        }
        directions.putIfAbsent("createdAt", Sort.Direction.DESC);
        directions.putIfAbsent("id", Sort.Direction.DESC);
        return Sort.by(directions.entrySet().stream()
                .map(entry -> new Sort.Order(entry.getValue(), entry.getKey()))
                .toList());
    }

    /**
     * 소스 유형별 기간, 진행 상태, 링크 규칙을 검증한다.
     *
     * <p>이력은 구분, 활동 기간, 진행 상태 순으로 확인하고 경험은 활동 기간과 관련 링크를
     * 차례로 확인한다. 자격증은 취득일·만료일 및 날짜 순서를 확인한 뒤 검증 링크를 확인한다.
     * 지원회사, 레퍼런스, 기타에는 {@link #validate}의 공통 입력 검증을 적용한다.
     *
     * @param sourceType 요청 소스 유형 코드
     * @param details 유형별 상세 입력
     * @throws ApiException 유형별 값 규칙을 위반한 경우
     */
    private static void validateDetails(SourceType sourceType, Map<String, Object> details) {
        switch (sourceType) {
            case CAREER_HISTORY -> {
                String historyType = (String) details.get("historyType");
                if (historyType != null && !Set.of("WORK", "STUDY", "TRAINING", "OTHER").contains(historyType)) {
                    Map<String, String> fieldErrors = Map.of("historyType", "이력 구분을 확인해 주세요.");
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
                }
                validateActivityPeriod(details);
                if (Boolean.TRUE.equals(details.get("ongoing")) && details.containsKey("endMonth")) {
                    Map<String, String> fieldErrors = Map.of("endMonth", "진행 중인 이력에는 종료 연월을 입력할 수 없습니다.");
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
                }
            }
            case EXPERIENCE -> {
                validateActivityPeriod(details);
                validateLink(details, "relatedLink");
            }
            case CERTIFICATION -> {
                validatePeriod(details, "issuedOn", "expiresOn", LocalDate.class, SourceDateFormat::parseDate);
                validateLink(details, "verificationLink");
            }
            case TARGET_COMPANY, REFERENCE, GUIDE, OTHER_TEXT -> {
                // 공통 입력 검증 이후 추가로 검사할 값 규칙이 없다.
            }
        }
    }

    /**
     * 이력과 경험에 공통으로 적용되는 활동 연월 형식과 기간 순서를 검증한다.
     *
     * @param details 시작 연월과 종료 연월을 포함할 수 있는 상세 입력
     * @throws ApiException 연월 형식이나 기간 순서를 위반한 경우
     */
    private static void validateActivityPeriod(Map<String, Object> details) {
        validatePeriod(details, "startMonth", "endMonth", YearMonth.class, SourceDateFormat::parseMonth);
    }

    /**
     * 시작과 종료를 한 번씩 파싱하고 기간 순서를 확인한다.
     *
     * <p>검증된 날짜 또는 연월을 상세 맵에 두어 도메인에서 다시 파싱하지 않는다.
     *
     * @param <T> 비교 가능한 날짜 또는 연월 값의 타입
     * @param details 유형별 상세 입력
     * @param startField 시작 날짜 또는 연월의 필드 이름
     * @param endField 종료 날짜 또는 연월의 필드 이름
     * @param dateType 바인딩된 날짜 타입
     * @param parse 문자열을 날짜나 연월로 변환하는 함수
     * @throws ApiException 시작이나 종료가 유효하지 않거나 종료가 시작보다 빠른 경우
     */
    private static <T extends Comparable<? super T>> void validatePeriod(
            Map<String, Object> details, String startField, String endField, Class<T> dateType, Function<String, T> parse) {
        T start = parseDate(details, startField, dateType, parse);
        T end = parseDate(details, endField, dateType, parse);
        try {
            CareerPeriodVo.of(start, end);
        } catch (IllegalArgumentException exception) {
            Map<String, String> fieldErrors = Map.of(endField, "시작 연월 또는 취득일과 같거나 이후여야 합니다.");
            throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
        }
        if (start != null) {
            details.put(startField, start);
        }
        if (end != null) {
            details.put(endField, end);
        }
    }

    /**
     * 입력 문자열을 날짜로 변환하고 유효하지 않은 날짜에 검증 예외를 던진다.
     *
     * @param <T> 비교 가능한 날짜 또는 연월 값의 타입
     * @param details 유형별 상세 입력
     * @param field 상세 입력의 필드 이름
     * @param dateType 바인딩된 날짜 타입
     * @param parse 문자열을 날짜나 연월로 변환하는 함수
     * @return 변환한 날짜 또는 입력이 없으면 null
     * @throws ApiException 형식이나 달력 날짜가 유효하지 않은 경우
     */
    private static <T> T parseDate(Map<String, Object> details, String field, Class<T> dateType, Function<String, T> parse) {
        Object value = details.get(field);
        if (value == null || dateType.isInstance(value)) {
            return dateType.cast(value);
        }
        if (value instanceof String text) {
            try {
                return parse.apply(text);
            } catch (DateTimeParseException exception) {
                Map<String, String> fieldErrors = Map.of(field, "날짜 형식을 확인해 주세요.");
                throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
            }
        }
        Map<String, String> fieldErrors = Map.of(field, "날짜 형식을 확인해 주세요.");
        throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
    }

    /**
     * 링크가 호스트가 있는 웹 주소인지 검증한다.
     *
     * @param details 유형별 상세 입력
     * @param field 상세 입력의 필드 이름
     * @throws ApiException 유효한 HTTP 또는 HTTPS 주소가 아닌 경우
     */
    private static void validateLink(Map<String, Object> details, String field) {
        String value = (String) details.get(field);
        if (value == null) {
            return;
        }
        try {
            URI link = URI.create(value);
            if (link.getHost() != null && ("https".equalsIgnoreCase(link.getScheme())
                    || "http".equalsIgnoreCase(link.getScheme()))) {
                return;
            }
        } catch (IllegalArgumentException exception) {
            // Report malformed links as field errors.
        }
        Map<String, String> fieldErrors = Map.of(field, "http 또는 https 웹 주소를 입력해 주세요.");
        throw new ApiException(ErrorCode.VALIDATION_FAILED, fieldErrors, HttpHeaders.EMPTY, null);
    }

    /**
     * 참고 범위를 검증하고 이전 문체 요청의 기본 범위를 적용한다.
     *
     * @param sourceType 요청 유형 코드
     * @param value 요청의 참고 범위
     * @return 정규화한 참고 범위
     * @throws ApiException 빈 목록, 중복, 미지원 값 또는 자동과 수동 범위를 혼용한 경우
     */
    private static List<String> validateScopes(String sourceType, Object value) {
        boolean legacy = "WRITING_STYLE".equals(sourceType);
        if (value == null) {
            return List.of(legacy ? "WRITING_STYLE" : "AUTO");
        }
        Set<String> allowed = Set.of("AUTO", "LAYOUT", "STRUCTURE", "WRITING_STYLE", "VISUAL_STYLE");
        if (!(value instanceof List<?> scopes) || scopes.isEmpty()
                || scopes.stream().anyMatch(scope -> !(scope instanceof String) || !allowed.contains(scope))
                || new HashSet<>(scopes).size() != scopes.size()
                || scopes.contains("AUTO") && scopes.size() > 1
                || legacy && !scopes.equals(List.of("WRITING_STYLE"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("referenceScopes", "참고 범위를 확인해 주세요."));
        }
        return scopes.stream().map(String.class::cast).toList();
    }

    /**
     * 새 파일과 유지하는 파일에 동일한 레퍼런스 형식 제한을 적용한다.
     *
     * @param contentType 파일 내용에서 판별한 유형
     * @throws ApiException PNG, JPEG, PDF 이외의 파일인 경우
     */
    public static void validateReferenceFile(String contentType) {
        if (!Set.of("image/png", "image/jpeg", "application/pdf").contains(contentType)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("attachments", "PNG, JPEG, PDF만 첨부할 수 있어요."));
        }
    }
}
