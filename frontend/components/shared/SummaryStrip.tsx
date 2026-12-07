import { Skeleton } from "@/components/ui/skeleton";

export interface SummaryItem {
  label: string;
  value: React.ReactNode;
  /** Secondary context under the value (a count, a period, a note), shown as given. */
  lines?: string[];
}

// Each cell draws its own top and left divider; the row is pulled up and left by 1px under the clipped frame, so
// the outer edge shows only the frame and every wrapped line is divided exactly like the first.
const CELL = "min-w-[11rem] flex-1 space-y-0.5 border-t border-l px-4 py-2.5";

/**
 * A row of metric cells (ADR-028, spec §4.5). Values come from props only: the strip knows nothing about
 * schedules or rows, so it cannot aggregate. Each cell is a group named by its label.
 */
export function SummaryStrip({
  items,
  loading = false,
  skeletonCount,
  skeletonTestId,
}: {
  items: SummaryItem[];
  loading?: boolean;
  skeletonCount?: number;
  skeletonTestId?: string;
}) {
  return (
    <div className="overflow-hidden rounded-lg border bg-card">
      <div className="-mt-px -ml-px flex flex-wrap">
        {loading
          ? Array.from({ length: skeletonCount ?? items.length }, (_, index) => (
              <div key={index} className={CELL}>
                <Skeleton data-testid={skeletonTestId} className="h-12 w-full" />
              </div>
            ))
          : items.map((item) => (
              <div key={item.label} role="group" aria-label={item.label} className={CELL}>
                <div className="text-xs text-muted-foreground">{item.label}</div>
                <div className="num text-base leading-[22px] font-bold break-words">{item.value}</div>
                {item.lines?.map((line) => (
                  <div key={line} className="text-xs text-muted-foreground">
                    {line}
                  </div>
                ))}
              </div>
            ))}
      </div>
    </div>
  );
}
