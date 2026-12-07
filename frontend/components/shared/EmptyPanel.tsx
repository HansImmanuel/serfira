/**
 * The empty state (ADR-028, spec §4.5): structure only. Each page passes the text and action it already shows;
 * the panel adds no copy of its own.
 */
export function EmptyPanel({ message, action }: { message: React.ReactNode; action?: React.ReactNode }) {
  return (
    <div className="flex flex-col items-center gap-3 px-4 py-8 text-center text-sm text-muted-foreground">
      <div>{message}</div>
      {action === undefined ? null : <div>{action}</div>}
    </div>
  );
}
