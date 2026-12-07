"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { BarChart3, FileText, PieChart, type LucideIcon } from "lucide-react";

import { useCanReadReports } from "@/hooks/useSession";
import { cn } from "@/lib/utils";

interface NavItem {
  href: string;
  label: string;
  icon: LucideIcon;
}

const NAV_ITEMS: NavItem[] = [{ href: "/contracts", label: "Kontrak", icon: FileText }];

/** FE §2.9/§2.10: both report pages, offered to the three reporting roles. */
const REPORT_ITEMS: NavItem[] = [
  { href: "/reports/aging", label: "Aging", icon: BarChart3 },
  { href: "/reports/outstanding", label: "Outstanding", icon: PieChart },
];

function NavLink({ item, pathname }: { item: NavItem; pathname: string }) {
  const active = pathname === item.href || pathname.startsWith(`${item.href}/`);
  const Icon = item.icon;
  return (
    <Link
      href={item.href}
      aria-current={active ? "page" : undefined}
      className={cn(
        "flex items-center gap-2 rounded-md px-2 py-1.5 text-sm focus-visible:outline-sidebar-foreground",
        active
          ? "bg-sidebar-accent font-bold text-sidebar-accent-foreground"
          : "text-sidebar-foreground hover:bg-sidebar-hover hover:text-sidebar-accent-foreground",
      )}
    >
      <Icon className="size-4" aria-hidden="true" />
      {item.label}
    </Link>
  );
}

export function AppSidebar() {
  const pathname = usePathname();
  const canReadReports = useCanReadReports();

  return (
    <aside className="hidden w-56 flex-col bg-sidebar px-3 py-4 text-sidebar-foreground md:flex">
      <div className="px-2 pb-4 text-lg font-bold text-sidebar-accent-foreground">Serfira</div>
      <nav className="flex flex-col gap-1" aria-label="Navigasi utama">
        {NAV_ITEMS.map((item) => (
          <NavLink key={item.href} item={item} pathname={pathname} />
        ))}
        {canReadReports ? (
          <div className="mt-4 flex flex-col gap-1" role="group" aria-labelledby="nav-reports">
            <div id="nav-reports" className="px-2 pb-1 text-xs text-sidebar-muted">
              Laporan
            </div>
            {REPORT_ITEMS.map((item) => (
              <NavLink key={item.href} item={item} pathname={pathname} />
            ))}
          </div>
        ) : null}
      </nav>
      <div className="mt-auto px-2 text-xs text-sidebar-muted">Fase 1–2 · operasional</div>
    </aside>
  );
}
