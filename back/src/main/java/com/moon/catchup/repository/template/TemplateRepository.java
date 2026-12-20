package com.moon.catchup.repository.template;

import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.repository.OwnedRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** 템플릿의 저장, 식별자 조회와 삭제를 처리한다. */
public interface TemplateRepository extends OwnedRepository<TemplateEntity> {
    /**
     * 식별자에 해당하는 템플릿을 한 DELETE 문으로 삭제한다.
     *
     * <p>별도의 존재 조회 없이 삭제 건수로 대상 유무를 판단할 수 있어, 같은 식별자를 동시에
     * 삭제하면 한 요청은 1을, 나머지는 0을 반환한다. 호출 흐름은 삭제할 엔티티를 먼저 조회하지 않는다.
     *
     * @param templateId 삭제할 템플릿 식별자
     * @return 삭제한 행 수. 대상이 없으면 0
     */
    @Modifying
    @Query("DELETE FROM TemplateEntity item WHERE item.id = :templateId AND " + OWNER_CONDITION)
    public int deleteTemplate(long templateId);
}
