package com.stressguard.analysis;

import com.stressguard.analysis.AnalysisDtos.DeleteResult;
import com.stressguard.analysis.AnalysisDtos.PredictionResponse;
import com.stressguard.audit.AuditService;
import com.stressguard.shared.error.InvalidRequestException;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.PageResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lists and deletes the signed-in person's own stored results. There is no way to name another person. */
@Service
@Transactional
public class PredictionService {

    private final PredictionStore store;
    private final AuditService audit;

    public PredictionService(PredictionStore store, AuditService audit) {
        this.store = store;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResponse<PredictionResponse> list(Instant from, Instant to, int page, int size) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new InvalidRequestException(List.of(Map.of("field", "from", "message", "must be before 'to'")));
        }
        UUID me = CurrentUser.require().userId();
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        List<PredictionResponse> rows = store.page(me, from, to, pageable.getPageSize(), pageable.getOffset());
        return PageResponse.of(new PageImpl<>(rows, pageable, store.count(me, from, to)), r -> r);
    }

    /** The right to erasure for the results: all of the person's own, at once. Their summaries are not touched. */
    public DeleteResult deleteAll() {
        int deleted = store.deleteAll(CurrentUser.require().userId());
        audit.event("STRESS_PREDICTIONS_DELETED").detail("deleted", deleted).save();
        return new DeleteResult(deleted);
    }
}
