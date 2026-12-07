"use client";

import { useState } from "react";

import { AgingContractTable } from "@/components/reports/AgingContractTable";
import { AccessDenied } from "@/components/shared/AccessDenied";
import { ErrorAlert } from "@/components/shared/ErrorAlert";
import { PageHeader } from "@/components/shared/PageHeader";
import { SummaryStrip, type SummaryItem } from "@/components/shared/SummaryStrip";
import { useAgingReport, useOutstandingReport } from "@/hooks/useReports";
import { useCanReadReports } from "@/hooks/useSession";
import { formatDate, formatMoney, formatRatioPercent } from "@/lib/format";
import type { OutstandingReport } from "@/types/report";

const METRIC_COUNT = 5;

function periodLabel(from: string, to: string): string {
  return `${formatDate(from)} – ${formatDate(to)}`;
}

/** The five ADR-026 metrics. Every value is the API's, formatted only (FE §2.10). */
function metricItems(report: OutstandingReport): SummaryItem[] {
  const { npl, collection, settlement_cash: settlementCash } = report;
  return [
    {
      label: "Total Outstanding",
      value: formatMoney(report.total_outstanding),
      lines: [`${report.active_contract_count} kontrak aktif`],
    },
    {
      label: "Total AR",
      value: formatMoney(report.accounts_receivable),
      lines: ["Jatuh tempo s.d. hari ini, termasuk masa tenggang"],
    },
    {
      label: "NPL",
      value: formatRatioPercent(npl.ratio),
      lines: [`${formatMoney(npl.outstanding)} · ${npl.contract_count} kontrak`],
    },
    {
      label: "Collection Rate MTD",
      value: formatRatioPercent(collection.rate),
      lines: [
        `${formatMoney(collection.collected)} / ${formatMoney(collection.due)}`,
        periodLabel(collection.period_from, collection.period_to),
      ],
    },
    {
      label: "Settlement Cash MTD",
      value: formatMoney(settlementCash.amount),
      lines: [periodLabel(settlementCash.period_from, settlementCash.period_to)],
    },
  ];
}

/**
 * Outstanding portfolio (FE §2.10, ADR-026): the T36 metric summary strip above the aging rows, with an NPL badge on
 * contracts that have an amount more than 90 days past due. The browser computes no metric. Strip and table
 * are separate requests that load and fail independently.
 */
export function OutstandingReportView() {
  const canRead = useCanReadReports();
  const [page, setPage] = useState(0);
  const metrics = useOutstandingReport(canRead);
  const aging = useAgingReport(page, canRead);

  if (!canRead) {
    return (
      <div className="space-y-3">
        <PageHeader title="Outstanding Portfolio" />
        <AccessDenied message="Laporan hanya tersedia untuk Admin Operasional, Finance dan Manajemen." />
      </div>
    );
  }

  return (
    <div className="space-y-5">
      <PageHeader
        title="Outstanding Portfolio"
        subtitle={metrics.data === undefined ? "Metrik portofolio hari ini." : `Per ${formatDate(metrics.data.as_of)}.`}
      />

      {metrics.isError ? (
        <ErrorAlert error={metrics.error} onRetry={() => void metrics.refetch()} />
      ) : (
        <SummaryStrip
          items={metrics.data === undefined ? [] : metricItems(metrics.data)}
          loading={metrics.data === undefined}
          skeletonCount={METRIC_COUNT}
          skeletonTestId="metric-skeleton"
        />
      )}

      <section className="space-y-2" aria-label="Rincian per kontrak">
        <h2 className="text-sm font-bold">Rincian per kontrak</h2>
        <AgingContractTable query={aging} page={page} onPageChange={setPage} showNplBadge />
      </section>
    </div>
  );
}
