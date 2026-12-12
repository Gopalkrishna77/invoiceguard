package com.invoiceguard.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.identity.IdentityDtos.ForgotPasswordRequest;
import com.invoiceguard.identity.IdentityDtos.LoginRequest;
import com.invoiceguard.identity.IdentityDtos.MeResponse;
import com.invoiceguard.identity.IdentityDtos.RegisterRequest;
import com.invoiceguard.identity.IdentityDtos.ResetPasswordRequest;
import com.invoiceguard.identity.IdentityDtos.SwitchOrganizationRequest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

@RestController
class AuthController {

	private final AccountService accounts;
	private final MembershipRepository memberships;
	private final Sessions sessions;
	private final CurrentMemberResolver currentMembers;

	AuthController(AccountService accounts, MembershipRepository memberships, Sessions sessions,
			CurrentMemberResolver currentMembers) {
		this.accounts = accounts;
		this.memberships = memberships;
		this.sessions = sessions;
		this.currentMembers = currentMembers;
	}

	@PostMapping("/api/v1/auth/register")
	@ResponseStatus(HttpStatus.CREATED)
	MeResponse register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		AccountService.SignInTarget target = accounts.register(body);
		sessions.signIn(target.userId(), target.organizationId(), request, response);
		return me(request);
	}

	@PostMapping("/api/v1/auth/login")
	MeResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
		AccountService.SignInTarget target = accounts.authenticate(body.email(), body.password(),
				request.getRemoteAddr());
		sessions.signIn(target.userId(), target.organizationId(), request, response);
		return me(request);
	}

	@PostMapping("/api/v1/auth/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void logout(HttpServletRequest request) {
		sessions.signOut(request);
	}

	@GetMapping("/api/v1/auth/me")
	MeResponse me(CurrentMember member) {
		return MeResponse.of(member, memberships.findActiveOrganizations(member.userId()));
	}

	@PostMapping("/api/v1/auth/switch-organization")
	MeResponse switchOrganization(CurrentMember member, @Valid @RequestBody SwitchOrganizationRequest body,
			HttpServletRequest request) {
		accounts.checkCanSwitchTo(member, body.organizationId());
		sessions.switchOrganization(body.organizationId(), request);
		return me(request);
	}

	@PostMapping("/api/v1/auth/forgot-password")
	@ResponseStatus(HttpStatus.ACCEPTED)
	void forgotPassword(@Valid @RequestBody ForgotPasswordRequest body, HttpServletRequest request) {
		accounts.requestPasswordReset(body.email(), request.getRemoteAddr());
	}

	@PostMapping("/api/v1/auth/reset-password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
		accounts.resetPassword(body.token(), body.password());
	}

	private MeResponse me(HttpServletRequest request) {
		CurrentMember member = currentMembers.resolve(request);
		return MeResponse.of(member, memberships.findActiveOrganizations(member.userId()));
	}
}
