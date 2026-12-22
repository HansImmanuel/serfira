package com.serfira.reporting.application;

import com.serfira.shared.clock.Clock;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;

/**
 * The two values that fix what a report shows: the business date it is about, and the recording instant up to
 * which history counts. Every source of one report execution receives the same pair.
 *
 * <p>For a business day the instant is the start of the next day in the business zone, so everything recorded
 * during the day counts and nothing recorded after it does. For today that instant is still ahead, which means
 * "everything recorded so far". A report that starts just before midnight and reads its data just after it
 * still shows only the day it was asked for.
 *
 * @param asOf   the business date: days past due and the collection period are measured against it
 * @param before an event counts when it was recorded strictly before this instant
 */
public record ReportCutoff(LocalDate asOf, OffsetDateTime before) {

	public ReportCutoff {
		Objects.requireNonNull(asOf, "asOf");
		Objects.requireNonNull(before, "before");
	}

	/** The cutoff of a whole business day. */
	public static ReportCutoff endOf(LocalDate asOf, ZoneId zone) {
		Objects.requireNonNull(asOf, "asOf");
		return new ReportCutoff(asOf, asOf.plusDays(1).atStartOfDay(zone).toOffsetDateTime());
	}

	/**
	 * The cutoff of a report requested over HTTP, which accepts today only. The clock is read once, here, so
	 * the date check and the cutoff cannot fall on different days.
	 *
	 * @param requested the requested business date; {@code null} means today
	 * @throws InvalidAsOfDateException if {@code requested} is not today
	 */
	public static ReportCutoff today(LocalDate requested, Clock clock) {
		LocalDate today = clock.now().atZoneSameInstant(clock.zone()).toLocalDate();
		if (requested != null && !requested.equals(today)) {
			throw new InvalidAsOfDateException("as_of must be today (" + today
					+ "); reports for other dates are not available");
		}
		return endOf(today, clock.zone());
	}
}
