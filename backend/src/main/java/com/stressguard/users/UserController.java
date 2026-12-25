package com.stressguard.users;

import com.stressguard.shared.security.Role;
import com.stressguard.shared.web.PageResponse;
import com.stressguard.users.UserDtos.ChangeRoleRequest;
import com.stressguard.users.UserDtos.CreateUserRequest;
import com.stressguard.users.UserDtos.InvitationResponse;
import com.stressguard.users.UserDtos.UpdateUserRequest;
import com.stressguard.users.UserDtos.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** People are shown with name, e-mail, role, branch and status only. There is no health data in this API. */
@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Users")
public class UserController {

    private final UserService service;

    public UserController(UserService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('USER_READ_ORG', 'USER_READ_BRANCH')")
    @Operation(summary = "List people (your organisation, or your branch for a Branch Manager)")
    public PageResponse<UserResponse> list(@RequestParam(required = false) String q,
                                           @RequestParam(required = false) Role role,
                                           @RequestParam(required = false) UUID branchId,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return service.list(q, role, branchId, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('USER_READ_ORG', 'USER_READ_BRANCH')")
    @Operation(summary = "One person")
    public UserResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('USER_CREATE')")
    @Operation(summary = "Invite a person. They set their own password with the activation token.")
    public InvitationResponse invite(@Valid @RequestBody CreateUserRequest request) {
        return service.invite(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('USER_UPDATE')")
    @Operation(summary = "Change name, branch and department of a person")
    public UserResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request) {
        return service.update(id, request);
    }

    @PutMapping("/{id}/role")
    @PreAuthorize("hasAuthority('USER_ROLE_ASSIGN')")
    @Operation(summary = "Change the role of a person")
    public UserResponse changeRole(@PathVariable UUID id, @Valid @RequestBody ChangeRoleRequest request) {
        return service.changeRole(id, request);
    }

    @PostMapping("/{id}/suspend")
    @PreAuthorize("hasAuthority('USER_SUSPEND')")
    @Operation(summary = "Suspend a person: their logins end at once")
    public UserResponse suspend(@PathVariable UUID id) {
        return service.suspend(id);
    }

    @PostMapping("/{id}/reactivate")
    @PreAuthorize("hasAuthority('USER_SUSPEND')")
    @Operation(summary = "Let a suspended person sign in again")
    public UserResponse reactivate(@PathVariable UUID id) {
        return service.reactivate(id);
    }
}
