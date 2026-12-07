"use client";

import { Loader2 } from "lucide-react";

import { AccessDenied } from "@/components/shared/AccessDenied";
import { EmptyPanel } from "@/components/shared/EmptyPanel";
import { ErrorAlert } from "@/components/shared/ErrorAlert";
import { LoadingSpinner } from "@/components/shared/LoadingSpinner";
import { MoneyDisplay } from "@/components/shared/MoneyDisplay";
import { PageHeader } from "@/components/shared/PageHeader";
import { SpentKeyAlert } from "@/components/shared/SpentKeyAlert";
import { StatusLabel, statusRowAttributes } from "@/components/shared/StatusIndicator";
import { SummaryStrip } from "@/components/shared/SummaryStrip";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Textarea } from "@/components/ui/textarea";
import { ApiError } from "@/lib/api";
import { CONTRAST_PAIRS, TOKENS, contrastRatio } from "@/lib/designTokens";

const STATUSES = [
  "DRAFT",
  "ACTIVE",
  "CLOSED",
  "TERMINATED",
  "PENDING",
  "PARTIALLY_PAID",
  "PAID",
  "OVERDUE",
  "SETTLED",
  "WRITTEN_OFF",
  "POSTED",
  "VOIDED",
  "SOMETHING_NEW",
];

const BUTTON_VARIANTS = ["default", "outline", "secondary", "ghost", "destructive", "link"] as const;

/** The eight row-layering combinations from spec §4.4. */
const ROW_CASES: { name: string; status: string; highlighted: boolean; hover: boolean }[] = [
  { name: "Plain", status: "PAID", highlighted: false, hover: false },
  { name: "Hover", status: "PAID", highlighted: false, hover: true },
  { name: "Selected", status: "PAID", highlighted: true, hover: false },
  { name: "Selected and hover", status: "PAID", highlighted: true, hover: true },
  { name: "Overdue", status: "OVERDUE", highlighted: false, hover: false },
  { name: "Overdue and hover", status: "OVERDUE", highlighted: false, hover: true },
  { name: "Overdue and selected", status: "OVERDUE", highlighted: true, hover: false },
  { name: "Overdue, selected and hover", status: "OVERDUE", highlighted: true, hover: true },
];

const SAMPLE_AMOUNTS = ["1111111.00", "8888888.00", "2242000.00", "99999999999999999.00"];

function Section({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="space-y-3 rounded-lg border bg-card p-4">
      <h2 className="text-sm font-bold">{title}</h2>
      {children}
    </section>
  );
}

export function StyleGuide() {
  return (
    <main className="mx-auto max-w-6xl space-y-4 p-5">
      <PageHeader
        title="Konsol style guide"
        subtitle="Development only. Every pattern of the standard in every state (ADR-028)."
      />

      <Section title="Type scale">
        <div className="space-y-1">
          <div className="text-lg leading-6 font-bold">Page title, 18px bold</div>
          <div className="text-sm font-bold">Section title, 14px bold</div>
          <div className="text-sm">UI baseline, 14px regular</div>
          <div className="text-[13px] leading-[18px]">Dense table cell, 13px regular</div>
          <div className="text-xs text-muted-foreground">Label and secondary text, 12px</div>
          <div className="num text-base leading-[22px] font-bold">Summary value, 16px bold: 0O 1lI 5S 8B</div>
        </div>
      </Section>

      <Section title="Contrast pairs">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Pair</TableHead>
              <TableHead>Sample</TableHead>
              <TableHead className="text-right">Ratio</TableHead>
              <TableHead className="text-right">Minimum</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {CONTRAST_PAIRS.map((entry) => (
              <TableRow key={entry.name}>
                <TableCell>{entry.name}</TableCell>
                <TableCell>
                  <span
                    className="inline-block rounded-sm border px-2"
                    style={{ color: TOKENS[entry.fg], backgroundColor: TOKENS[entry.bg] }}
                  >
                    Sample text
                  </span>
                </TableCell>
                <TableCell className="num text-right">
                  {contrastRatio(TOKENS[entry.fg], TOKENS[entry.bg]).toFixed(2)}:1
                </TableCell>
                <TableCell className="num text-right">{entry.min}:1</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Section>

      <Section title="Status labels, including an unmapped value">
        <div className="flex flex-wrap gap-2">
          {STATUSES.map((status) => (
            <StatusLabel key={status} status={status} className={status === "WRITTEN_OFF" ? "line-through" : undefined} />
          ))}
        </div>
      </Section>

      <Section title="Buttons">
        <p className="text-xs text-muted-foreground">Hover is shown live with the pointer.</p>
        <div className="space-y-2">
          {BUTTON_VARIANTS.map((variant) => (
            <div key={variant} className="flex flex-wrap items-center gap-2">
              <span className="w-24 text-xs text-muted-foreground">{variant}</span>
              <Button variant={variant}>Default</Button>
              <Button variant={variant} className="ring-2 ring-ring ring-offset-2 ring-offset-background">
                Focused
              </Button>
              <Button variant={variant} disabled>
                Disabled
              </Button>
              <Button variant={variant} disabled>
                <Loader2 className="animate-spin" aria-hidden="true" />
                Pending
              </Button>
              <Button variant={variant} size="sm">
                Small
              </Button>
            </div>
          ))}
        </div>
      </Section>

      <Section title="Form controls">
        <div className="grid gap-4 md:grid-cols-3">
          <div className="space-y-2">
            <Label htmlFor="sg-default">Default</Label>
            <Input id="sg-default" placeholder="Placeholder" />
          </div>
          <div className="space-y-2">
            <Label htmlFor="sg-invalid">Invalid</Label>
            <Input id="sg-invalid" aria-invalid defaultValue="abc" />
            <p className="text-xs text-destructive">Inline message below the field.</p>
          </div>
          <div className="space-y-2">
            <Label htmlFor="sg-disabled">Disabled</Label>
            <Input id="sg-disabled" disabled defaultValue="Read only" />
          </div>
          <div className="space-y-2 md:col-span-3">
            <Label htmlFor="sg-textarea">Textarea</Label>
            <Textarea id="sg-textarea" placeholder="Reason" />
          </div>
        </div>
      </Section>

      <Section title="Summary strip">
        <SummaryStrip
          items={[
            { label: "Outstanding", value: <MoneyDisplay value="16000000.00" /> },
            { label: "Ceiling amount", value: <MoneyDisplay value="99999999999999999.00" /> },
            { label: "With a secondary line", value: "3,2%", lines: ["Rp 1.000.000 · 2 kontrak"] },
          ]}
        />
        <SummaryStrip items={[]} loading skeletonCount={3} />
      </Section>

      <Section title="Row layering and money alignment">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Case</TableHead>
              <TableHead>Status</TableHead>
              <TableHead className="text-right">Amount</TableHead>
              <TableHead className="text-right">Action</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {ROW_CASES.map((row, index) => (
              <TableRow
                key={row.name}
                {...statusRowAttributes(row.status)}
                data-highlighted={row.highlighted ? "true" : undefined}
                data-force-hover={row.hover ? "true" : undefined}
              >
                <TableCell>{row.name}</TableCell>
                <TableCell>
                  <StatusLabel status={row.status} />
                </TableCell>
                <TableCell className="num text-right">
                  <MoneyDisplay value={SAMPLE_AMOUNTS[index % SAMPLE_AMOUNTS.length]} />
                </TableCell>
                <TableCell className="text-right">
                  <Button
                    variant="ghost"
                    size="sm"
                    className={
                      row.name === "Overdue and selected" ? "ring-2 ring-ring ring-offset-2 ring-offset-background" : undefined
                    }
                  >
                    {row.name === "Overdue and selected" ? "Focused action" : "Action"}
                  </Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Section>

      <Section title="State panels">
        <div className="grid gap-4 md:grid-cols-2">
          <div className="rounded-lg border">
            <LoadingSpinner label="Loading" />
            <div className="space-y-2 p-3">
              <Skeleton className="h-5 w-full" />
              <Skeleton className="h-5 w-full" />
            </div>
          </div>
          <div className="rounded-lg border">
            <EmptyPanel message="Empty message passed in by the page." />
          </div>
          <ErrorAlert error={new ApiError("INTERNAL_ERROR", "Error message from the API.", 500)} onRetry={() => {}} />
          <AccessDenied message="Denied message passed in by the page." />
          <SpentKeyAlert
            title="Spent key alert"
            error={new ApiError("IDEMPOTENCY_KEY_EXPIRED", "Expired.", 409)}
            onRestart={() => {}}
          >
            Check the outcome, then start a new form.
          </SpentKeyAlert>
          <Alert>
            <AlertTitle>Unknown outcome alert</AlertTitle>
            <AlertDescription>The result is not known yet; retry sends the same request again.</AlertDescription>
          </Alert>
        </div>
      </Section>

      <Section title="Dialog">
        <Dialog>
          <DialogTrigger asChild>
            <Button variant="outline">Open dialog</Button>
          </DialogTrigger>
          <DialogContent>
            <DialogHeader>
              <DialogTitle>Dialog title</DialogTitle>
              <DialogDescription>Dialogs get more room than tables: 20px padding and 16px between fields.</DialogDescription>
            </DialogHeader>
            <div className="space-y-2">
              <Label htmlFor="sg-dialog-reason">Reason</Label>
              <Textarea id="sg-dialog-reason" />
            </div>
            <DialogFooter>
              <DialogClose asChild>
                <Button variant="outline">Close</Button>
              </DialogClose>
              <Button variant="destructive">Confirm</Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
      </Section>
    </main>
  );
}
