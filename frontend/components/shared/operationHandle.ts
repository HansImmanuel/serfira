/**
 * How a table row opens a write dialog mounted outside the Tabs (FE §2.11, §2.12). Radix unmounts inactive tab
 * content, so the dialog lives in Contract Detail and a row only asks it to open for its own target.
 *
 * <p>`open(target)` switches to `target` only while the dialog's operation is settled: nothing in flight, no
 * unknown outcome and no spent key. Otherwise it reopens that unresolved operation on its own target, so a
 * lost response is never abandoned for a new one.
 */
export interface OperationDialogHandle<T> {
  open(target: T): void;
}
