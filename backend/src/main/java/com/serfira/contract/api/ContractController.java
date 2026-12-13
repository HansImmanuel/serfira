package com.serfira.contract.api;

import com.serfira.contract.application.ContractCommandService;
import com.serfira.contract.application.ContractQueryService;
import com.serfira.contract.domain.ContractStatus;
import com.serfira.ledger.domain.LedgerRefType;
import com.serfira.shared.api.ApiResponse;
import com.serfira.shared.api.PageResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Contract HTTP surface (PRD C-1/C-2/C-4, DM §2). HTTP concerns only — every rule lives in the
 * application/domain layers, and every response travels in the standard {@code {data, error}}
 * envelope (TS §2.2).
 *
 * <p>Authorization follows the Addendum §3.4 matrix, enforced in one matcher table in
 * {@code ResourceServerSecurityConfiguration} (ADR-015): writes need ADMIN_OPERASIONAL, reads need
 * ADMIN_OPERASIONAL, FINANCE or MANAJEMEN. The constants below only document that table for OpenAPI.
 */
@RestController
@RequestMapping("/api/v1/contracts")
@Tag(name = "Contracts", description = "Contract drafting, activation and servicing reads")
public class ContractController {

	private static final String UNAUTHORIZED_DESCRIPTION = "UNAUTHORIZED - missing or invalid bearer token "
			+ "(bad signature, expired, no exp, or a sub that is not a user id)";
	private static final String FORBIDDEN_ADMIN_ONLY = "FORBIDDEN - allowed role: ADMIN_OPERASIONAL";
	private static final String FORBIDDEN_READ_ROLES = "FORBIDDEN - allowed roles: ADMIN_OPERASIONAL, FINANCE, MANAJEMEN";
	private static final String FORBIDDEN_STATEMENT_ROLES = "FORBIDDEN - allowed roles: ADMIN_OPERASIONAL, FINANCE";

	private final ContractCommandService commands;
	private final ContractQueryService queries;

	public ContractController(ContractCommandService commands, ContractQueryService queries) {
		this.commands = commands;
		this.queries = queries;
	}

	@PostMapping
	@Operation(summary = "Create a DRAFT contract",
			description = """
					Creates a contract in DRAFT. No schedule is generated yet — activation does that (PRD C-2).
					`principal` is computed server-side as `asset_price - down_payment` and is not accepted from the client.
					An existing customer is reused when both NIK and phone match; a NIK registered with another phone,
					or a phone owned by another customer, is rejected with 409.
					The financed asset is resolved by `serial_no` (then `plate_no`) and reused; a customer may not hold two
					live contracts for the same asset (409 DUPLICATE_CONTRACT).
					Repeating the request with the same `Idempotency-Key` returns the original contract instead of creating a second one.
					Customer PII is returned masked.""")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201",
					description = "Contract created (or the original one, replayed for an identical retry)"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
					description = "VALIDATION_ERROR - invalid payload, missing Idempotency-Key"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_ADMIN_ONLY),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
					description = "DUPLICATE_CONTRACT / CONFLICT — live contract for the same asset, "
							+ "customer identity conflict, or a reused Idempotency-Key with a different payload; "
							+ "IDEMPOTENCY_KEY_EXPIRED — the Idempotency-Key was already used past its retention "
							+ "window, so it is spent (mint a fresh key)")
	})
	public ResponseEntity<ApiResponse<ContractResponse>> create(
			@Parameter(description = "Endpoint-scoped retry key (TS §2.2/§2.5)", required = true)
			@RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
			@Valid @RequestBody CreateContractRequest request) {
		ContractResponse created = commands.create(idempotencyKey, request);
		URI location = ServletUriComponentsBuilder.fromCurrentRequest()
				.path("/{id}")
				.buildAndExpand(created.id())
				.toUri();
		return ResponseEntity.created(location).body(ApiResponse.ok(created));
	}

	@PostMapping("/{id}/activate")
	@Operation(summary = "Activate a DRAFT contract and generate its schedule",
			description = """
					Transitions DRAFT -> ACTIVE and persists the repayment schedule in one transaction (PRD C-2).
					The body carries the `version` the client read; a DRAFT that changed since is
					409 CONCURRENT_MODIFICATION. With `start_date` null or absent, the effective start date is the
					contract's `planned_start_date`. An explicit `start_date` overrides it (real disbursement date).
					Activation is idempotent by state: repeating it on an ACTIVE contract returns the current
					representation without writing anything, whatever version is sent; a conflicting `start_date`
					on an already ACTIVE contract, or a CLOSED/TERMINATED contract, is 409 CONTRACT_STATE_INVALID.
					The schedule uses the configuration in force on the activation date.""")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
					description = "Contract activated, or already active (idempotent repeat)"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_ADMIN_ONLY),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
					description = "CONTRACT_NOT_FOUND - no such contract"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
					description = "VALIDATION_ERROR - missing body or version"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
					description = "CONTRACT_STATE_INVALID - already active with a different start date, "
							+ "closed/terminated, or no start date could be resolved; "
							+ "CONCURRENT_MODIFICATION - the draft changed since the client read it")
	})
	public ApiResponse<ContractResponse> activate(
			@PathVariable UUID id,
			@Valid @RequestBody ActivateContractRequest request) {
		return ApiResponse.ok(commands.activate(id, request.startDate(), request.version()));
	}

	@PutMapping("/{id}")
	@Operation(summary = "Update a DRAFT contract",
			description = """
					Replaces the terms of a DRAFT contract (PRD C-5). The body is the create body plus the
					`version` the client read, and it is validated exactly like create.
					The customer and asset are resolved by identity as on create: an existing row is reused
					unchanged and an unknown identity creates a new one. An existing customer or asset is never
					edited, because it can be shared with other contracts.
					A contract that changed since the client read it is 409 CONCURRENT_MODIFICATION; a contract
					that is no longer DRAFT is 409 CONTRACT_STATE_INVALID.""")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
					description = "Draft updated"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
					description = "VALIDATION_ERROR - invalid payload or missing version"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_ADMIN_ONLY),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
					description = "CONTRACT_NOT_FOUND - no such contract"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409",
					description = "CONTRACT_STATE_INVALID - the contract is no longer DRAFT; "
							+ "CONCURRENT_MODIFICATION - the contract changed since the client read it; "
							+ "DUPLICATE_CONTRACT - the customer already has a live contract for that asset; "
							+ "CONFLICT - customer or asset identity conflict")
	})
	public ApiResponse<ContractResponse> update(
			@PathVariable UUID id,
			@Valid @RequestBody UpdateContractRequest request) {
		return ApiResponse.ok(commands.update(id, request));
	}

	@GetMapping
	@Operation(summary = "List contracts",
			description = """
					Paged list (PRD C-4): optional `status` filter and `q` free-text filter over contract number or
					customer name. `outstanding` is null for DRAFT contracts (no schedule yet).
					Customer PII is returned masked.""")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
					description = "One page of contracts"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
					description = "VALIDATION_ERROR - unknown sort property, bad direction, or paging out of range"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_READ_ROLES)
	})
	public ApiResponse<PageResponse<ContractListItem>> list(
			@Parameter(description = "Filter by contract status")
			@RequestParam(required = false) ContractStatus status,
			@Parameter(description = "Free text over contract_no or customer name")
			@RequestParam(name = "q", required = false) String query,
			@Parameter(description = "0-based page index")
			@RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size (1..100)")
			@RequestParam(defaultValue = "20") int size,
			@Parameter(description = "Sort token: created_at | contract_no | status, "
					+ "optionally with ,asc|,desc (default created_at,desc)")
			@RequestParam(required = false) String sort) {
		return ApiResponse.ok(queries.list(status, query, page, size, sort));
	}

	@GetMapping("/{id}")
	@Operation(summary = "Contract detail",
			description = "Detail plus outstanding (principal residual + recognized interest residual + effective "
					+ "penalty residual). `outstanding` is null while the contract is DRAFT. PII is masked.")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "The contract"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_READ_ROLES),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
					description = "CONTRACT_NOT_FOUND - no such contract")
	})
	public ApiResponse<ContractResponse> detail(@PathVariable UUID id) {
		return ApiResponse.ok(queries.detail(id));
	}

	@GetMapping("/{id}/installments")
	@Operation(summary = "Contract schedule",
			description = "Installments ordered by period. Empty for a DRAFT contract (the schedule is generated at "
					+ "activation). Each row reports paid/settled/written-off separately plus its outstanding.")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
					description = "The schedule, oldest period first"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_READ_ROLES),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
					description = "CONTRACT_NOT_FOUND - no such contract")
	})
	public ApiResponse<List<InstallmentResponse>> installments(@PathVariable UUID id) {
		return ApiResponse.ok(queries.installments(id));
	}

	@GetMapping("/{id}/statement")
	@Operation(summary = "Contract statement (rekening koran)",
			description = """
					A chronological list of the contract's posted ledger movements (PRD C-5, FE §2.7). The
					statement is ledger-literal (ADR-013 A-8): each row is one `journal_line` touching the
					contract, with `debit`/`credit` the posted line amounts — not a running balance and not
					re-interpreted into a customer view. A reversal entry appears as its own row flagged
					`is_reversal`; posted history is never hidden.
					Optional filters: `ref_type` (one event type) and a `from`/`to` business-date range
					(Asia/Jakarta, both inclusive). A DRAFT contract has posted nothing, so its statement is an
					empty page. Allowed roles: ADMIN_OPERASIONAL, FINANCE (Addendum §3.4).""")
	@ApiResponses({
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
					description = "One page of statement rows, oldest entry_date first"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
					description = "VALIDATION_ERROR - from after to, an unparseable date, an unknown ref_type, "
							+ "or paging out of range"),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
					description = UNAUTHORIZED_DESCRIPTION),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
					description = FORBIDDEN_STATEMENT_ROLES),
			@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
					description = "CONTRACT_NOT_FOUND - no such contract")
	})
	public ApiResponse<PageResponse<ContractStatementRow>> statement(
			@PathVariable UUID id,
			@Parameter(description = "Filter to one event type (PAYMENT, BILLING, PENALTY_ACCRUAL, …)")
			@RequestParam(name = "ref_type", required = false) LedgerRefType refType,
			@Parameter(description = "Inclusive start date (Asia/Jakarta); omit for no lower bound")
			@RequestParam(name = "from", required = false)
			@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@Parameter(description = "Inclusive end date (Asia/Jakarta); omit for no upper bound")
			@RequestParam(name = "to", required = false)
			@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@Parameter(description = "0-based page index")
			@RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size (1..100)")
			@RequestParam(defaultValue = "20") int size) {
		return ApiResponse.ok(queries.statement(id, refType, from, to, page, size));
	}
}