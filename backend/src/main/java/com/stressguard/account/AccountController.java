package com.stressguard.account;

import com.stressguard.account.AccountDtos.ErasureRequest;
import com.stressguard.account.AccountDtos.ErasureResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The person's own account: download everything about them, or erase it. Always and only their own. */
@RestController
@RequestMapping("/api/v1/me")
@Tag(name = "My account and data")
public class AccountController {

    private final AccountService service;

    public AccountController(AccountService service) {
        this.service = service;
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('DATA_EXPORT_OWN')")
    @Operation(summary = "Download a copy of all your own personal data",
            description = "One JSON file: your account, consents, devices, readings, daily summaries, analysis results and the "
                    + "security-log entries about your own actions. Never your password hash or other people's data. "
                    + "Limited to a few calls per 10 minutes.")
    public void export(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"stressguard-my-data-" + LocalDate.now(ZoneOffset.UTC) + ".json\"");
        response.setHeader("Cache-Control", "no-store");
        service.writeExport(response.getOutputStream());
    }

    @PostMapping("/erasure")
    @PreAuthorize("hasAuthority('ACCOUNT_ERASE_OWN')")
    @Operation(summary = "Erase your own account and all your own personal data (cannot be undone)",
            description = "Needs your current password and the word DELETE. Removes your readings, summaries, analysis results, "
                    + "devices, consents, sessions and your account, and ends your sessions. The append-only security log is not "
                    + "changed; the answer says what is kept. Refused for the platform operator and for the only administrator "
                    + "of an organisation that still has other people (409).")
    public ErasureResponse erase(@Valid @RequestBody ErasureRequest request) {
        return service.erase(request);
    }
}
