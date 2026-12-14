package com.serfira.shared.job.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.QueryTimeoutException;

import com.serfira.shared.audit.AuditContext;
import com.serfira.shared.clock.FixedClock;
import com.serfira.shared.concurrency.Sleeper;

/**
 * The shared run lifecycle of the batch cleanup jobs: SYSTEM actor, stale-run cleanup, the page loop until a
 * short page, the retry of a transient page failure with backoff, and the finalization of the run row.
 */
class PagedCleanupRunnerTest {

	private static final String JOB = "test-cleanup";
	private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
	private static final UUID RUN_ID = UUID.randomUUID();

	private final JobRunService jobRuns = mock(JobRunService.class);
	private final AuditContext auditContext = new AuditContext();
	private final RecordingSleeper sleeper = new RecordingSleeper();
	private final PagedCleanupRunner runner =
			new PagedCleanupRunner(jobRuns, auditContext, new FixedClock(TODAY), sleeper);

	@BeforeEach
	void startReturnsARunId() {
		when(jobRuns.start(JOB, TODAY)).thenReturn(RUN_ID);
	}

	@Test
	void drainsFullPagesUntilAShortPageAndCompletesWithTheTotal() {
		ScriptedPages pages = new ScriptedPages(3, 3, 1);
		AtomicReference<UUID> actor = new AtomicReference<>();
		AtomicInteger setUps = new AtomicInteger();

		runner.run(JOB, 3, () -> {
			setUps.incrementAndGet();
			actor.set(auditContext.actorId());
			return pages;
		});

		assertThat(pages.limits).containsExactly(3, 3, 3);
		assertThat(setUps).hasValue(1);
		assertThat(actor.get()).isEqualTo(AuditContext.SYSTEM_USER_ID);
		InOrder order = inOrder(jobRuns);
		order.verify(jobRuns).abandonStaleRuns(List.of(JOB));
		order.verify(jobRuns).start(JOB, TODAY);
		order.verify(jobRuns).complete(RUN_ID, 7, 0);
		verify(jobRuns, never()).failHard(eq(RUN_ID), anyInt(), anyInt());
		assertThat(sleeper.recordedMillis).isEmpty();
	}

	@Test
	void anEmptyFirstPageCompletesWithZero() {
		runner.run(JOB, 3, () -> new ScriptedPages(0));

		verify(jobRuns).complete(RUN_ID, 0, 0);
	}

	@Test
	void retriesATransientPageFailureWithBackoffThenCarriesOn() {
		ScriptedPages pages = new ScriptedPages(2);
		pages.failNext(new QueryTimeoutException("slow"), new QueryTimeoutException("slow"));

		runner.run(JOB, 3, () -> pages);

		assertThat(sleeper.recordedMillis).containsExactly(50L, 150L);
		verify(jobRuns).complete(RUN_ID, 2, 0);
	}

	@Test
	void exhaustedRetriesMarkTheRunFailedWithThePartialCountAndRethrow() {
		ScriptedPages pages = new ScriptedPages(3);
		QueryTimeoutException last = new QueryTimeoutException("down 5");
		// The first page succeeds, then every attempt at the second page fails.
		pages.failAfterFirstPage(new QueryTimeoutException("down 1"), new QueryTimeoutException("down 2"),
				new QueryTimeoutException("down 3"), new QueryTimeoutException("down 4"), last);

		assertThatThrownBy(() -> runner.run(JOB, 3, () -> pages)).isSameAs(last);

		assertThat(sleeper.recordedMillis).containsExactly(50L, 150L, 400L, 1000L);
		verify(jobRuns).failHard(RUN_ID, 3, 0);
		verify(jobRuns, never()).complete(eq(RUN_ID), anyInt(), anyInt());
	}

	@Test
	void aFailHardThatThrowsIsSuppressedAndTheOriginalCauseRethrown() {
		IllegalStateException cause = new IllegalStateException("page bug");
		RuntimeException finalization = new RuntimeException("job_run unavailable");
		doThrow(finalization).when(jobRuns).failHard(RUN_ID, 0, 0);

		assertThatThrownBy(() -> runner.run(JOB, 3, () -> limit -> {
			throw cause;
		})).isSameAs(cause);

		assertThat(cause.getSuppressed()).containsExactly(finalization);
	}

	@Test
	void aPageDeleteThatCannotBeBuiltMarksTheRunFailedAndRethrows() {
		IllegalStateException cause = new IllegalStateException("cutoff unavailable");

		assertThatThrownBy(() -> runner.run(JOB, 3, () -> {
			throw cause;
		})).isSameAs(cause);

		verify(jobRuns).failHard(RUN_ID, 0, 0);
		verify(jobRuns, never()).complete(eq(RUN_ID), anyInt(), anyInt());
		assertThat(cause.getSuppressed()).isEmpty();
	}

	@Test
	void aFailHardThatThrowsAfterAFailedPageDeleteSetUpIsSuppressed() {
		IllegalStateException cause = new IllegalStateException("cutoff unavailable");
		RuntimeException finalization = new RuntimeException("job_run unavailable");
		doThrow(finalization).when(jobRuns).failHard(RUN_ID, 0, 0);

		assertThatThrownBy(() -> runner.run(JOB, 3, () -> {
			throw cause;
		})).isSameAs(cause);

		assertThat(cause.getSuppressed()).containsExactly(finalization);
	}

	@Test
	void aNonRetryableFailureIsNotRetried() {
		// Only a DataAccessException is retried.
		IllegalStateException cause = new IllegalStateException("not a data access failure");
		AtomicInteger calls = new AtomicInteger();

		assertThatThrownBy(() -> runner.run(JOB, 3, () -> limit -> {
			calls.incrementAndGet();
			throw cause;
		})).isSameAs(cause);

		assertThat(calls).hasValue(1);
		assertThat(sleeper.recordedMillis).isEmpty();
		verify(jobRuns).failHard(RUN_ID, 0, 0);
	}

	@Test
	void aFailureToRecordCompletionStillFinalizesTheRun() {
		RuntimeException completion = new RuntimeException("complete failed");
		doThrow(completion).when(jobRuns).complete(RUN_ID, 1, 0);

		assertThatThrownBy(() -> runner.run(JOB, 3, () -> new ScriptedPages(1))).isSameAs(completion);

		verify(jobRuns).failHard(RUN_ID, 1, 0);
	}

	@Test
	void aNonPositiveBatchSizeIsRejectedBeforeAnyRunIsStarted() {
		assertThatThrownBy(() -> runner.run(JOB, 0, () -> new ScriptedPages(0)))
				.isInstanceOf(IllegalArgumentException.class);

		verify(jobRuns, never()).start(eq(JOB), eq(TODAY));
	}

	/** A page delete that returns scripted page sizes, optionally failing first. */
	private static final class ScriptedPages implements PagedCleanupRunner.PageDelete {

		private final Deque<Integer> sizes = new ArrayDeque<>();
		private final Deque<RuntimeException> failures = new ArrayDeque<>();
		private final List<Integer> limits = new ArrayList<>();
		private final Deque<RuntimeException> failuresAfterFirstPage = new ArrayDeque<>();
		private int pagesReturned;

		ScriptedPages(int... sizes) {
			for (int size : sizes) {
				this.sizes.add(size);
			}
		}

		void failNext(RuntimeException... failures) {
			this.failures.addAll(List.of(failures));
		}

		void failAfterFirstPage(RuntimeException... failures) {
			this.failuresAfterFirstPage.addAll(List.of(failures));
		}

		@Override
		public int deletePage(int limit) {
			if (!failures.isEmpty()) {
				throw failures.poll();
			}
			if (pagesReturned == 1 && !failuresAfterFirstPage.isEmpty()) {
				throw failuresAfterFirstPage.poll();
			}
			limits.add(limit);
			pagesReturned++;
			return sizes.poll();
		}
	}

	private static final class RecordingSleeper implements Sleeper {

		private final List<Long> recordedMillis = new ArrayList<>();

		@Override
		public void sleep(long millis) {
			recordedMillis.add(millis);
		}
	}
}
