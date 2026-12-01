package com.autolog.server.domain.account.controller;

import com.autolog.server.domain.account.dto.request.DepositRequest;
import com.autolog.server.domain.account.dto.response.AccountListResponse;
import com.autolog.server.domain.account.dto.response.DepositResponse;
import com.autolog.server.domain.account.facade.DepositFacade;
import com.autolog.server.domain.account.service.AccountService;
import com.autolog.server.global.web.CurrentUserId;
import com.autolog.server.global.web.RequestHeaders;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
@RequiredArgsConstructor
public class AccountController {

	private final AccountService accountService;
	private final DepositFacade depositFacade;

	@GetMapping
	public ResponseEntity<AccountListResponse> getMyAccounts(@CurrentUserId Long userId) {
		return ResponseEntity.ok(accountService.getMyAccounts(userId));
	}

	/** 모의 충전 (KRW). */
	@PostMapping("/deposits")
	public ResponseEntity<DepositResponse> deposit(@CurrentUserId Long userId,
			@RequestHeader(RequestHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
			@Valid @RequestBody DepositRequest request) {
		return ResponseEntity.status(HttpStatus.CREATED).body(depositFacade.deposit(userId, idempotencyKey, request));
	}
}
