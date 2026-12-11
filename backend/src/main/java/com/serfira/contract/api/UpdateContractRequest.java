package com.serfira.contract.api;

import com.serfira.contract.domain.InterestScheme;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Replace the terms of a DRAFT contract. The fields and their validation are exactly those of
 * {@link CreateContractRequest}, plus the {@code version} the client last read.
 *
 * <p>The customer and asset are resolved by identity the same way as on create: an existing row is reused
 * unchanged, an unknown identity creates a new row. An update never edits an existing customer or asset,
 * because those rows can be shared with other contracts.
 *
 * <p>{@code version} is the contract's {@code version} from the read the client edited. When the contract
 * has changed since, the update is rejected with 409 {@code CONCURRENT_MODIFICATION} instead of silently
 * overwriting another operator's edit.
 */
public record UpdateContractRequest(
		@Valid @NotNull CreateCustomerRequest customer,
		@Valid @NotNull CreateAssetRequest asset,
		@NotNull @DecimalMin("0.01") BigDecimal assetPrice,
		@NotNull @DecimalMin("0.00") BigDecimal downPayment,
		@Min(1) @Max(120) int tenorMonths,
		@NotNull InterestScheme interestScheme,
		@NotNull @DecimalMin("0.0000") @DecimalMax("1.0000") BigDecimal interestRate,
		@NotNull LocalDate plannedStartDate,
		@NotNull @Min(0) Long version) {

	/** The revised terms in the create shape, so update and create share one validation path. */
	public CreateContractRequest terms() {
		return new CreateContractRequest(customer, asset, assetPrice, downPayment, tenorMonths, interestScheme,
				interestRate, plannedStartDate);
	}
}
