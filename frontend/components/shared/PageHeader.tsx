/**
 * Page header (ADR-028, spec §4.5): an optional back link, the title with its status, secondary text, and an
 * action area that wraps.
 */
export function PageHeader({
  back,
  title,
  status,
  subtitle,
  actions,
}: {
  back?: React.ReactNode;
  title: React.ReactNode;
  status?: React.ReactNode;
  subtitle?: React.ReactNode;
  actions?: React.ReactNode;
}) {
  return (
    <div className="flex flex-wrap items-end justify-between gap-3">
      <div className="min-w-0 space-y-1">
        {back}
        <div className="flex flex-wrap items-center gap-2.5">
          <h1 className="text-lg leading-6 font-bold">{title}</h1>
          {status}
        </div>
        {subtitle === undefined ? null : <div className="text-sm text-muted-foreground">{subtitle}</div>}
      </div>
      {actions === undefined ? null : <div className="flex flex-wrap gap-2 md:justify-end">{actions}</div>}
    </div>
  );
}
