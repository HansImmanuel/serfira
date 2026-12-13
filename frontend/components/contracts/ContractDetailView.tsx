"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useRef, useState } from "react";
import { ArrowLeft, ExternalLink, Wallet } from "lucide-react";

import { ActivateContractButton } from "@/components/contracts/ActivateContractButton";
import { ContractStatusBadge } from "@/components/contracts/ContractStatusBadge";
import { CreditPanel } from "@/components/contracts/CreditPanel";
import { InstallmentTable } from "@/components/contracts/InstallmentTable";
import { PenaltyAdjustmentDialog } from "@/components/contracts/PenaltyAdjustmentDialog";
import { SettlementDialog } from "@/components/contracts/SettlementDialog";
import { WriteOffDialog } from "@/components/contracts/WriteOffDialog";
import { ContractPaymentsPanel } from "@/components/payments/ContractPaymentsPanel";
import { VoidPaymentDialog } from "@/components/payments/VoidPaymentDialog";
import { DateDisplay } from "@/components/shared/DateDisplay";
import { ErrorAlert } from "@/components/shared/ErrorAlert";
import { LoadingSpinner } from "@/components/shared/LoadingSpinner";
import { MoneyDisplay } from "@/components/shared/MoneyDisplay";
import type { OperationDialogHandle } from "@/components/shared/operationHandle";
import { PageHeader } from "@/components/shared/PageHeader";
import { SummaryStrip } from "@/components/shared/SummaryStrip";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useContract, useInstallments } from "@/hooks/useContract";
import { useCanReadCredit, useCanReadPayments, useCanReadStatement, useCanWrite } from "@/hooks/useSession";
import { rateFractionToPercent } from "@/lib/decimal";
import type { Installment } from "@/types/contract";
import type { ContractPayment } from "@/types/payment";

function Field({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="min-w-0 space-y-0.5">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="min-w-0 text-sm [overflow-wrap:anywhere]">{children}</dd>
    </div>
  );
}

/**
 * Contract detail (FE §2.4): header with the lifecycle status, the customer/asset/financing facts,
 * and the schedule, credit and ledger tabs. Every amount is rendered from the API; nothing is
 * recomputed except the two derived schedule columns `InstallmentTable` documents.
 */
export function ContractDetailView({ contractId }: { contractId: string }) {
  const contract = useContract(contractId);
  const installments = useInstallments(contractId, contract.data?.status !== "DRAFT");
  const canWrite = useCanWrite();
  const canReadCredit = useCanReadCredit();
  const canReadPayments = useCanReadPayments();
  const canReadStatement = useCanReadStatement();
  const searchParams = useSearchParams();
  const voidDialog = useRef<OperationDialogHandle<ContractPayment>>(null);
  const penaltyDialog = useRef<OperationDialogHandle<Installment>>(null);
  const [voidUnresolved, setVoidUnresolved] = useState(false);
  const [penaltyUnresolved, setPenaltyUnresolved] = useState(false);
  const tabsRef = useRef<HTMLDivElement>(null);
  // Where focus goes when a dialog closes and the row button that opened it is gone: the active tab.
  const activeTab = () => tabsRef.current?.querySelector<HTMLElement>('[role="tab"][data-state="active"]') ?? null;

  if (contract.isPending) {
    return <LoadingSpinner label="Memuat kontrak…" />;
  }
  // The page-level error only when nothing was ever loaded. A failed background refetch keeps the cached
  // contract on screen, and with it the write dialogs: a settlement or write-off whose response was lost
  // must stay retryable with its key even when the refetch that follows fails too (T39 decision 8).
  if (contract.data === undefined) {
    return (
      <ErrorAlert
        error={contract.error}
        title="Kontrak tidak dapat dimuat"
        onRetry={() => void contract.refetch()}
      />
    );
  }

  const detail = contract.data;
  // The tab and the highlighted payment come from the URL (T39 decision 11); a tab this role cannot see
  // falls back to the schedule.
  const visibleTabs = new Set<string>(["schedule"]);
  if (canReadPayments) visibleTabs.add("payments");
  if (canReadCredit) visibleTabs.add("credit");
  if (canReadStatement) visibleTabs.add("ledger");
  const requestedTab = searchParams.get("tab");
  const initialTab = requestedTab !== null && visibleTabs.has(requestedTab) ? requestedTab : "schedule";
  const highlightId = searchParams.get("payment");
  // Voiding the last payment of a contract closed by MATURITY reopens it (ADR-020 D5); other states offer no
  // new void, and the server stays the authority (PAYMENT_NOT_VOIDABLE).
  const canStartVoid =
    detail.status === "ACTIVE" || (detail.status === "CLOSED" && detail.closed_reason === "MATURITY");

  return (
    <div className="space-y-3">
      {contract.isError ? (
        <ErrorAlert
          error={contract.error}
          title="Kontrak mungkin tidak terbaru"
          onRetry={() => void contract.refetch()}
        />
      ) : null}
      <PageHeader
        back={
          <Button asChild variant="ghost" size="sm" className="-ml-2">
            <Link href="/contracts">
              <ArrowLeft className="size-4" aria-hidden="true" />
              Daftar kontrak
            </Link>
          </Button>
        }
        title={<span className="num">{detail.contract_no}</span>}
        status={<ContractStatusBadge status={detail.status} />}
        subtitle={detail.customer.full_name}
        actions={
          <>
            {canReadStatement ? (
              <Button asChild variant="outline" size="sm">
                <Link href={`/contracts/${detail.id}/statement`}>
                  <ExternalLink className="size-4" aria-hidden="true" />
                  Rekening koran
                </Link>
              </Button>
            ) : null}
            {detail.status === "ACTIVE" && canWrite ? (
              <Button asChild size="sm">
                <Link href={`/contracts/${detail.id}/payments/new`}>
                  <Wallet className="size-4" aria-hidden="true" />
                  Catat Pembayaran
                </Link>
              </Button>
            ) : null}
            {canWrite ? (
              // Mounted whatever the status (T39 decision 8): a settlement whose response was lost may have
              // closed the contract, and its retry must stay reachable. The status gates only a new one.
              <SettlementDialog contractId={detail.id} canStartNew={detail.status === "ACTIVE"} />
            ) : null}
            {canWrite ? (
              <WriteOffDialog
                contractId={detail.id}
                contractNo={detail.contract_no}
                canStartNew={detail.status === "ACTIVE"}
                version={detail.version}
              />
            ) : null}
            {canWrite ? (
              // Outside the Tabs, which unmount inactive content: a void whose outcome is unknown keeps its key
              // across a tab switch (FE §2.11). Rows open it through the handle.
              <VoidPaymentDialog
                ref={voidDialog}
                contractId={detail.id}
                canStartNew={canStartVoid}
                returnFocusFallback={activeTab}
                onUnresolvedChange={setVoidUnresolved}
              />
            ) : null}
            {canWrite && voidUnresolved ? (
              // The row that opened an unresolved void may be gone (the refetch shows it VOIDED): this reaches it.
              <Button size="sm" variant="outline" onClick={() => voidDialog.current?.resume()}>
                Lanjutkan pembatalan pembayaran
              </Button>
            ) : null}
            {canWrite ? (
              <PenaltyAdjustmentDialog
                ref={penaltyDialog}
                contractId={detail.id}
                canStartNew={detail.status === "ACTIVE"}
                installments={installments.data}
                returnFocusFallback={activeTab}
                onUnresolvedChange={setPenaltyUnresolved}
              />
            ) : null}
            {canWrite && penaltyUnresolved ? (
              // The Denda button may be gone (a lost waive cleared the last penalty, or the contract closed).
              <Button size="sm" variant="outline" onClick={() => penaltyDialog.current?.resume()}>
                Lanjutkan penyesuaian denda
              </Button>
            ) : null}
            {detail.status === "DRAFT" && canWrite ? (
              <ActivateContractButton
                contractId={detail.id}
                plannedStartDate={detail.planned_start_date}
                version={detail.version}
              />
            ) : null}
          </>
        }
      />

      <SummaryStrip
        items={[
          {
            label: "Outstanding",
            value: <MoneyDisplay value={detail.outstanding} />,
          },
          // Schedule figures come from the server's summary (null for a DRAFT, shown as –), never from the rows.
          { label: "Tunggakan", value: <MoneyDisplay value={detail.summary?.arrears_amount} /> },
          { label: "Angsuran overdue", value: detail.summary ? String(detail.summary.overdue_installment_count) : "–" },
          { label: "Jatuh tempo berikutnya", value: <DateDisplay value={detail.summary?.next_due_date} /> },
          {
            label: "Angsuran terbayar",
            value: detail.summary
              ? `${detail.summary.paid_installment_count} dari ${detail.summary.total_installment_count}`
              : "–",
          },
          { label: "Plafon", value: <MoneyDisplay value={detail.principal} /> },
          { label: "Tenor", value: `${detail.tenor_months} bulan` },
          {
            label: "Bunga",
            value: `${rateFractionToPercent(detail.interest_rate)}% / bulan · ${detail.interest_scheme}`,
          },
          {
            label: "Tanggal efektif",
            value: <DateDisplay value={detail.start_date} />,
          },
        ]}
      />

      <div className="grid gap-3 min-[1440px]:grid-cols-[minmax(0,1fr)_300px]">
        <div className="min-w-0">
          <Tabs ref={tabsRef} defaultValue={initialTab} className="gap-3">
            <TabsList>
              <TabsTrigger value="schedule">Jadwal</TabsTrigger>
              {canReadPayments ? <TabsTrigger value="payments">Pembayaran</TabsTrigger> : null}
              {canReadCredit ? <TabsTrigger value="credit">Kredit</TabsTrigger> : null}
              {canReadStatement ? <TabsTrigger value="ledger">Ledger</TabsTrigger> : null}
            </TabsList>

            <TabsContent value="schedule">
              <div className="rounded-lg border bg-card">
                {installments.isPending ? (
                  <LoadingSpinner label="Memuat jadwal angsuran…" />
                ) : installments.isError ? (
                  <div className="p-4">
                    <ErrorAlert
                      error={installments.error}
                      title="Jadwal tidak dapat dimuat"
                      onRetry={() => void installments.refetch()}
                    />
                  </div>
                ) : (
                  <InstallmentTable
                    installments={installments.data}
                    onAdjustPenalty={
                      canWrite && detail.status === "ACTIVE"
                        ? (installment) => penaltyDialog.current?.open(installment)
                        : undefined
                    }
                  />
                )}
              </div>
            </TabsContent>

            {canReadPayments ? (
              <TabsContent value="payments">
                <ContractPaymentsPanel
                  contractId={detail.id}
                  installments={installments.data}
                  highlightId={highlightId}
                  onVoid={canWrite && canStartVoid ? (payment) => voidDialog.current?.open(payment) : undefined}
                />
              </TabsContent>
            ) : null}

            {canReadCredit ? (
              <TabsContent value="credit">
                <CreditPanel contractId={detail.id} contractStatus={detail.status} />
              </TabsContent>
            ) : null}

            {canReadStatement ? (
              <TabsContent value="ledger">
                <Card>
                  <CardHeader>
                    <CardTitle>Rekening koran</CardTitle>
                  </CardHeader>
                  <CardContent className="space-y-3 text-sm">
                    <p className="text-muted-foreground">
                      Mutasi ledger kontrak ditampilkan apa adanya (debit/kredit literal, tanpa saldo berjalan).
                    </p>
                    <Button asChild variant="outline" size="sm">
                      <Link href={`/contracts/${detail.id}/statement`}>Buka rekening koran</Link>
                    </Button>
                  </CardContent>
                </Card>
              </TabsContent>
            ) : null}
          </Tabs>
        </div>

        <aside className="grid content-start gap-3 min-[1200px]:grid-cols-3 min-[1440px]:grid-cols-1">
          <Card size="sm">
            <CardHeader>
              <CardTitle>Nasabah</CardTitle>
            </CardHeader>
            <CardContent>
              <dl className="grid gap-3">
                <Field label="Nama">{detail.customer.full_name}</Field>
                <Field label="NIK">
                  <span className="num">{detail.customer.nik}</span>
                </Field>
                <Field label="Telepon">
                  <span className="num">{detail.customer.phone}</span>
                </Field>
                <Field label="Alamat">{detail.customer.address ?? "–"}</Field>
              </dl>
            </CardContent>
          </Card>

          <Card size="sm">
            <CardHeader>
              <CardTitle>Aset</CardTitle>
            </CardHeader>
            <CardContent>
              <dl className="grid gap-3">
                <Field label="Tipe">{detail.asset.asset_type}</Field>
                <Field label="Merek / Model">
                  {detail.asset.brand} {detail.asset.model}
                </Field>
                <Field label="No. seri">{detail.asset.serial_no ?? "–"}</Field>
                <Field label="No. plat">{detail.asset.plate_no ?? "–"}</Field>
              </dl>
            </CardContent>
          </Card>

          <Card size="sm">
            <CardHeader>
              <CardTitle>Pembiayaan</CardTitle>
            </CardHeader>
            <CardContent>
              <dl className="grid gap-3">
                <Field label="Harga aset">
                  <MoneyDisplay value={detail.asset_price} />
                </Field>
                <Field label="Uang muka">
                  <MoneyDisplay value={detail.down_payment} />
                </Field>
                <Field label="Tanggal rencana">
                  <DateDisplay value={detail.planned_start_date} />
                </Field>
              </dl>
            </CardContent>
          </Card>
        </aside>
      </div>
    </div>
  );
}
