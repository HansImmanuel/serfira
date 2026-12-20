package com.serfira.contract.application;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * The receivable of every contract as it stood at an instant, rebuilt from the recorded history alone: the
 * lifecycle events, the journal, and the append-only payment, credit, penalty and settlement rows. Nothing is
 * read from the mutable status or amount columns except the schedule and the one-shot write-off pair.
 *
 * <p>An event counts when it was recorded strictly before {@code before}. A correction recorded later counts
 * from the moment it was recorded and never changes an earlier instant, so the answer for a past instant is
 * fixed once that instant has passed.
 *
 * <p>The implementation never reads the clock. A caller that also reads other sources passes the same
 * {@code before} to all of them and calls them inside one transaction, so that they read one database snapshot.
 */
public interface HistoricalReceivablePort {

	/** Every contract activated before {@code before}, in contract-number order. */
	List<HistoricalContract> contractsAsAt(OffsetDateTime before);
}
