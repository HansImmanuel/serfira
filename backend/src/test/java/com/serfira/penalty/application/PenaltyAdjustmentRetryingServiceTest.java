package com.serfira.penalty.application;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.serfira.penalty.domain.PenaltyAdjustmentType;
import com.serfira.shared.concurrency.Sleeper;
import com.serfira.shared.error.ConflictException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Retry policy of the penalty adjustment (F4, T45 review). A waiver that clears the last amount owed updates the
 * installment and then MATURITY-closes the contract, while a payment void locks the contract first and then
 * updates installments, so the two can deadlock (40P01). The waiver must retry that like an optimistic-lock
 * conflict rather than surface a 500.
 */
class PenaltyAdjustmentRetryingServiceTest {

	private static final UUID CONTRACT_ID = UUID.randomUUID();
	private static final UUID INSTALLMENT_ID = UUID.randomUUID();
	private static final PenaltyAdjustmentType TYPE = PenaltyAdjustmentType.values()[0];
	private static final BigDecimal AMOUNT = new BigDecimal("10.00");
	private static final String REASON = "reason";
	private static final String KEY = "adjustment-key";

	private final PenaltyAdjustmentService adjustments = mock(PenaltyAdjustmentService.class);
	private final RecordingSleeper sleeper = new RecordingSleeper();
	private final PenaltyAdjustmentRetryingService retrying = new PenaltyAdjustmentRetryingService(adjustments, sleeper);

	@Test
	void retriesADeadlockWithAConcurrentVoidThenSucceeds() {
		PenaltyAdjustmentResult expected = mock(PenaltyAdjustmentResult.class);
		when(adjustments.adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY))
				.thenThrow(new PessimisticLockingFailureException("could not execute statement",
						new SQLException("ERROR: deadlock detected", "40P01")))
				.thenReturn(expected);

		PenaltyAdjustmentResult actual = retrying.adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY);

		assertThat(actual).isSameAs(expected);
		verify(adjustments, times(2)).adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY);
		assertThat(sleeper.recordedMillis).containsExactly(50L);
	}

	@Test
	void stillRetriesOptimisticLockConflicts() {
		PenaltyAdjustmentResult expected = mock(PenaltyAdjustmentResult.class);
		when(adjustments.adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY))
				.thenThrow(new ObjectOptimisticLockingFailureException(Object.class, "installment-1"))
				.thenReturn(expected);

		assertThat(retrying.adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY)).isSameAs(expected);
	}

	@Test
	void doesNotRetryBusinessConflicts() {
		ConflictException overWaive = new ConflictException("amount exceeds the remaining effective penalty");
		when(adjustments.adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY)).thenThrow(overWaive);

		assertThatThrownBy(() -> retrying.adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY))
				.isSameAs(overWaive);
		verify(adjustments, times(1)).adjust(CONTRACT_ID, INSTALLMENT_ID, TYPE, AMOUNT, REASON, KEY);
	}

	private static final class RecordingSleeper implements Sleeper {
		private final List<Long> recordedMillis = new ArrayList<>();

		@Override
		public void sleep(long millis) {
			recordedMillis.add(millis);
		}
	}
}
