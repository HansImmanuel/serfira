import { Skeleton } from "@/components/ui/skeleton";

export interface SummaryItem {
  label: string;
  value: React.ReactNode;
  /** Secondary context under the value (a count, a period, a note), shown as given. */
  lines?: string[];
}

// Each cell draws its own top and left divider; the row is pulled up and left by 1px under the clipped frame, so
// the outer edge shows only the frame and every wrapped line is divided exactly like the first. Cells start at
// 11rem and grow; with no explicit min-width a cell never shrinks below its widest word, so a wide amount moves its
// cell to its own line instead of breaking between digits. max-w-full caps that minimum at the strip width, where
// break-word wraps an amount that is wider than the whole strip (narrow phones, enlarged text) instead of clipping.
const CELL = "grow basis-44 max-w-full space-y-0.5 border-t border-l px-4 py-2.5";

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
                <div className="num text-base leading-[22px] font-bold wrap-break-word">{item.value}</div>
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
