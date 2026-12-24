package com.serfira.reporting.application;

import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.clock.SystemClock;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The cutoff of a business day is the start of the next day in Jakarta, from a single clock reading. */
class ReportCutoffTest {

	private static final LocalDate DAY = LocalDate.of(2026, 3, 31);
	private static final OffsetDateTime NEXT_MIDNIGHT = OffsetDateTime.parse("2026-04-01T00:00:00+07:00");

	@Test
	void aBusinessDayEndsAtTheNextMidnightInJakarta() {
		assertThat(ReportCutoff.endOf(DAY, SystemClock.SERFIRA_ZONE))
				.isEqualTo(new ReportCutoff(DAY, NEXT_MIDNIGHT));
	}

	@Test
	void todayIsTheJakartaDateOfTheClockInstant() {
		FixedClock clock = new FixedClock(DAY);
		// 23:59:59 in Jakarta, expressed in UTC: still 31 March.
		clock.set(OffsetDateTime.parse("2026-03-31T16:59:59Z"));
		assertThat(ReportCutoff.today(null, clock)).isEqualTo(new ReportCutoff(DAY, NEXT_MIDNIGHT));

		// One second later it is 1 April in Jakarta, although UTC still says 31 March.
		clock.set(OffsetDateTime.parse("2026-03-31T17:00:00Z"));
		assertThat(ReportCutoff.today(null, clock).asOf()).isEqualTo(LocalDate.of(2026, 4, 1));
	}

	@Test
	void onlyTodayIsAccepted() {
		FixedClock clock = new FixedClock(DAY);

		assertThat(ReportCutoff.today(DAY, clock).asOf()).isEqualTo(DAY);
		assertThatThrownBy(() -> ReportCutoff.today(DAY.minusDays(1), clock))
				.isInstanceOf(InvalidAsOfDateException.class);
		assertThatThrownBy(() -> ReportCutoff.today(DAY.plusDays(1), clock))
				.isInstanceOf(InvalidAsOfDateException.class);
	}

	@Test
	void theClockIsReadOnce() {
		Clock clock = mock(Clock.class);
		when(clock.zone()).thenReturn(SystemClock.SERFIRA_ZONE);
		when(clock.now()).thenReturn(OffsetDateTime.parse("2026-03-31T10:00:00+07:00"));

		ReportCutoff.today(DAY, clock);

		verify(clock, times(1)).now();
		verify(clock, never()).today();
		verify(clock, never()).instant();
	}
}
