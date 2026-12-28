package com.stressguard.checkin;

import com.stressguard.audit.AuditService;
import com.stressguard.checkin.CheckinDtos.CheckinRequest;
import com.stressguard.checkin.CheckinDtos.CheckinResponse;
import com.stressguard.checkin.CheckinDtos.Saved;
import com.stressguard.consent.ConsentPurpose;
import com.stressguard.consent.ConsentService;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.error.InvalidRequestException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.PageResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person's own daily sleep and mood notes.
 *
 * <p>Order of checks when saving: sign-in and permission (controller) -> shape of the request (bean validation) ->
 * consent -> the rules below -> store. Reading and deleting need no consent: a person can always see and remove
 * what is kept about them, also after they withdrew the consent. The audit log gets counts and the word "created"
 * or "replaced", never a value and never the day.
 */
@Service
@Transactional
public class CheckinService {

    /** A person's clock may be a day ahead of UTC (time zones), so tomorrow in UTC is still accepted. Nothing later. */
    static final int FUTURE_DAYS = 1;
    /** Older notes than this are refused: a check-in is a daily habit, not an archive. */
    static final int PAST_DAYS = 366;

    private final CheckinStore store;
    private final ConsentService consent;
    private final AuditService audit;
    private final Clock clock;

    public CheckinService(CheckinStore store, ConsentService consent, AuditService audit, Clock clock) {
        this.store = store;
        this.consent = consent;
        this.audit = audit;
        this.clock = clock;
    }

    public Saved save(LocalDate day, CheckinRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        consent.requireGranted(ConsentPurpose.WELLNESS_CHECKIN);

        InvalidRequestException.Collector problems = new InvalidRequestException.Collector();
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (request.isEmpty()) {
            problems.add("body", "needs at least one of sleepHours, sleepQuality or mood");
        }
        if (day.isAfter(today.plusDays(FUTURE_DAYS))) {
            problems.add("day", "is in the future");
        }
        if (day.isBefore(today.minusDays(PAST_DAYS))) {
            problems.add("day", "is more than " + PAST_DAYS + " days ago");
        }
        problems.throwIfAny();

        Saved saved = store.upsert(me.orgId(), me.userId(), day, request);
        audit.event("CHECKIN_SAVED").detail("created", saved.created()).save();
        return saved;
    }

    @Transactional(readOnly = true)
    public PageResponse<CheckinResponse> list(LocalDate from, LocalDate to, int page, int size) {
        if (from != null && to != null && from.isAfter(to)) {
            InvalidRequestException.Collector problems = new InvalidRequestException.Collector();
            problems.add("from", "must not be after 'to'");
            problems.throwIfAny();
        }
        java.util.UUID me = CurrentUser.require().userId();
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        List<CheckinResponse> rows = store.page(me, from, to, pageable.getPageSize(), pageable.getOffset());
        long total = store.count(me, from, to);
        int pages = (int) ((total + pageable.getPageSize() - 1) / pageable.getPageSize());
        return new PageResponse<>(rows, pageable.getPageNumber(), pageable.getPageSize(), total, pages);
    }

    public void delete(LocalDate day) {
        AuthenticatedUser me = CurrentUser.require();
        if (!store.delete(me.userId(), day)) {
            throw ApiException.notFound("Check-in");
        }
        audit.event("CHECKIN_DELETED").save();
    }
}
