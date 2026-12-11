# Fullstack Roadmap Day R26: Angular Material, CDK and Tailwind (Table + Sort + Paginator, Dialog, Form Fields, Theming, Responsive Layout, Accessibility)

**Goal:** build the screens every enterprise Angular app has (a data table with sorting, paging and filtering; an edit dialog; validated form fields) with Angular Material, make them accessible, theme them to your company's colours, and know when and how to use Tailwind CSS next to (or instead of) Material.

**Plan position:** Month 5, Angular advanced day 2. Uses R17 (components, content projection), R18 (signals, `viewChild`), R21 (`merge`, `switchMap`), R23 (reactive forms) and R24 (HttpClient against a Spring `Page<T>`).

**How this note was verified:** real **`@angular/material` and `@angular/cdk` 22.3.2**, compiled with `ngc` (strict templates) and rendered in node v24.22.1 with `TestBed` on the server testing platform (the domino DOM). Clicks were real `click()` calls on the rendered elements. Two hand models were checked against the real library on random input: `MatTableDataSource` filtering + sorting (4,000 random tables, 0 mismatches) and the CDK `ListKeyManager` keyboard navigation (24,000 random key presses, 0 mismatches **after two model fixes I disclose in §10**). The Material theme was compiled with real **Dart Sass 1.109.0**, and Tailwind with the real **Tailwind CSS v4.3.5 CLI**. **Not run:** a real browser, so nothing here measured pixels, real focus movement, animations, `BreakpointObserver` (needs `matchMedia`), or a real screen reader; those parts say **from memory, not run on the box**.

---

## 1. What Material, CDK and Tailwind are
> **In one line:** **Angular Material** is Google's ready-made component library (buttons, tables, dialogs) following Material Design 3; the **CDK** (Component Dev Kit) is the behaviour layer underneath it (overlays, focus, keyboard, drag and drop, virtual scroll) that you can use without Material's look; **Tailwind** is a CSS toolkit of tiny utility classes (`p-4`, `rounded-xl`) for building your own look.
>
> **Picture:** building a house. Material = buying ready-made kitchen units (fast, consistent, you accept their style). CDK = buying only the hinges, drawer runners and locks, then making your own doors. Tailwind = a box of standard bricks and paint in fixed sizes and colours: you build any shape, quickly, but you build it.

**New terms:**
- **Component library**: pre-built, tested UI components with a consistent design.
- **Design system**: the rules (colours, spacing, typography, components) a company's apps follow. Material is one; many companies build their own on the CDK.
- **Design token**: a named design value (`--mat-sys-primary`, `--color-brand`) used instead of hard-coded colours, so you can re-theme by changing tokens.
- **Utility-first CSS**: style by composing single-purpose classes in the HTML (`class="p-4 text-sm"`) instead of writing a CSS rule per component.
- **Accessibility (a11y)**: making the app usable with a keyboard, a screen reader, zoom, high contrast. In many countries (and in many enterprise contracts) it's a legal requirement (WCAG 2.1/2.2 AA).
- **ARIA**: HTML attributes (`role`, `aria-label`, `aria-live`, `aria-invalid`) that tell assistive technology what an element is and what state it's in.

| Need | Pick |
|---|---|
| Internal enterprise app, fast delivery, consistent look | **Material** |
| Company has its own design system | **CDK** behaviours + your own styles (often Tailwind) |
| Marketing pages, highly custom look | **Tailwind** |
| Both | Material for complex widgets (table, datepicker, dialog) + Tailwind for layout and spacing (watch the CSS reset, §7) |

## 2. Data table with sort, paginator and filter
> **In one line:** `mat-table` renders rows from a data source; `MatTableDataSource` does client-side **filter -> sort -> page** for you once you connect `matSort` and `mat-paginator`.
>
> **Picture:** an Excel sheet: the filter box hides rows, clicking a column header sorts, and the page control shows 20 rows at a time.

**New terms:**
- **Column definition** (`matColumnDef`): a named template for a header cell and a body cell.
- **Row definition** (`matHeaderRowDef`, `matRowDef`): which columns, in which order, a row shows. Change the array to show/hide/reorder columns.
- **`MatTableDataSource<T>`**: an in-memory data source with `data`, `filter`, `sort`, `paginator`, `filterPredicate`, `sortingDataAccessor`.
- **`*matNoDataRow`**: a row shown when the filter leaves nothing.

```ts
import { AfterViewInit, Component, viewChild } from '@angular/core';
import { MatTableDataSource, MatTableModule } from '@angular/material/table';
import { MatSort, MatSortModule } from '@angular/material/sort';
import { MatPaginator, MatPaginatorModule } from '@angular/material/paginator';

interface Vessel { imo: string; name: string; flag: string; teu: number }
const DATA: Vessel[] = [
  { imo: '9300001', name: 'EVER GIVEN', flag: 'PA', teu: 20124 }, { imo: '9300002', name: 'ESSEX', flag: 'IN', teu: 4800 },
  { imo: '9300003', name: 'MSC GULSUN', flag: 'PA', teu: 23756 }, { imo: '9300004', name: 'HMM ALGECIRAS', flag: 'KR', teu: 23964 },
  { imo: '9300005', name: 'jag arnav', flag: 'IN', teu: 1200 },   // lower case on purpose
];
@Component({
  selector: 'vessel-table',
  imports: [MatTableModule, MatSortModule, MatPaginatorModule],
  template: `
    <table mat-table [dataSource]="ds" matSort aria-label="Vessels">
      <ng-container matColumnDef="name"><th mat-header-cell *matHeaderCellDef mat-sort-header>Name</th><td mat-cell *matCellDef="let v">{{ v.name }}</td></ng-container>
      <ng-container matColumnDef="flag"><th mat-header-cell *matHeaderCellDef>Flag</th><td mat-cell *matCellDef="let v">{{ v.flag }}</td></ng-container>
      <ng-container matColumnDef="teu"><th mat-header-cell *matHeaderCellDef mat-sort-header>TEU</th><td mat-cell *matCellDef="let v">{{ v.teu }}</td></ng-container>
      <tr mat-header-row *matHeaderRowDef="cols"></tr>
      <tr mat-row *matRowDef="let row; columns: cols"></tr>
      <tr class="mat-mdc-no-data-row" *matNoDataRow><td colspan="3">No vessels match "{{ ds.filter }}"</td></tr>
    </table>
    <mat-paginator [pageSize]="2" [pageSizeOptions]="[2, 5]" aria-label="Vessel pages" />`,
})
class VesselTable implements AfterViewInit {
  cols = ['name', 'flag', 'teu'];
  ds = new MatTableDataSource<Vessel>(DATA);
  sort = viewChild.required(MatSort); paginator = viewChild.required(MatPaginator);
  ngAfterViewInit() { this.ds.sort = this.sort(); this.ds.paginator = this.paginator(); }
}
const f = TestBed.createComponent(VesselTable); await f.whenStable();
const el: HTMLElement = f.nativeElement, c = f.componentInstance;
const rows = () => Array.from(el.querySelectorAll('tr[mat-row], tr.mat-mdc-no-data-row')).map((r) => Array.from(r.querySelectorAll('td')).map((td) => td.textContent!.trim()).join('/')).join(' | ');
const pager = () => el.querySelector('.mat-mdc-paginator-range-label')?.textContent?.trim();
const show = async (l: string) => { await f.whenStable(); console.log(l.padEnd(30), '|', rows(), '|', pager()); };
await show('initial (page 1, size 2)');
const header = (n: number) => el.querySelectorAll('th[mat-sort-header]')[n] as HTMLElement;
header(0).click(); await show('click Name (asc)');
console.log('  aria-sort on Name header:', header(0).getAttribute('aria-sort'));
header(0).click(); await show('click Name again (desc)');
header(0).click(); await show('click Name 3rd time (no sort)');
header(1).click(); await show('click TEU (asc)');
c.paginator().nextPage(); await show('next page');
c.ds.filter = 'pa'; await show("filter 'pa'");
console.log('  filteredData:', c.ds.filteredData.length, '| data:', c.ds.data.length);
c.ds.filter = 'zzz'; await show("filter 'zzz'");
c.ds.filter = ''; c.ds.sortingDataAccessor = (v, col) => (col === 'name' ? v.name.toLowerCase() : (v as any)[col]);
c.sort().sort({ id: 'name', start: 'asc', disableClear: false }); c.paginator().firstPage(); c.paginator()._changePageSize(5); await show('case-insensitive name sort');
console.log('table role attrs: table role =', el.querySelector('table')!.getAttribute('role'), '| header cell role =', el.querySelector('th')!.getAttribute('role'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial (page 1, size 2)       | EVER GIVEN/PA/20124 | ESSEX/IN/4800 | 1 – 2 of 5
click Name (asc)               | ESSEX/IN/4800 | EVER GIVEN/PA/20124 | 1 – 2 of 5
  aria-sort on Name header: ascending
click Name again (desc)        | jag arnav/IN/1200 | MSC GULSUN/PA/23756 | 1 – 2 of 5
click Name 3rd time (no sort)  | EVER GIVEN/PA/20124 | ESSEX/IN/4800 | 1 – 2 of 5
click TEU (asc)                | jag arnav/IN/1200 | ESSEX/IN/4800 | 1 – 2 of 5
next page                      | EVER GIVEN/PA/20124 | MSC GULSUN/PA/23756 | 3 – 4 of 5
filter 'pa'                    | EVER GIVEN/PA/20124 | MSC GULSUN/PA/23756 | 1 – 2 of 2
  filteredData: 2 | data: 5
filter 'zzz'                   | No vessels match "zzz" | 0 of 0
case-insensitive name sort     | ESSEX/IN/4800 | EVER GIVEN/PA/20124 | HMM ALGECIRAS/KR/23964 | jag arnav/IN/1200 | MSC GULSUN/PA/23756 | 1 – 5 of 5
table role attrs: table role = table | header cell role = columnheader
```

**Dry run:**
1. Initial: 5 vessels, page size 2 -> rows 1–2 in the original order, label `1 – 2 of 5`.
2. Click **Name** -> ascending: `ESSEX`, `EVER GIVEN`. The header gets `aria-sort="ascending"`, so screen readers announce the sort.
3. Click again -> **descending**, and `jag arnav` (lower case) comes **first**. Real gotcha: the default comparison is plain JavaScript `<`/`>` on strings, i.e. **Unicode code points**, where every lower-case letter sorts after every capital. Users see that as a bug.
4. Third click -> **no sort** (original order). That's the default cycle `asc -> desc -> none`; set `matSortDisableClear` to remove the "none" step.
5. Sort by TEU -> numeric (1200, 4800, ...): the default accessor converts number-like values to numbers.
6. Next page -> `3 – 4 of 5`.
7. Filter `'pa'` -> 2 rows and the paginator **jumped back to page 1** (`1 – 2 of 2`): when the filtered length shrinks, the data source moves the page index to the last valid page. `filteredData` has 2, `data` still 5.
8. Filter `'zzz'` -> the no-data row.
9. Fix for step 3: a custom `sortingDataAccessor` that lower-cases names -> `ESSEX, EVER GIVEN, HMM ALGECIRAS, jag arnav, MSC GULSUN`. (For proper language-aware order use `a.localeCompare(b, 'en-IN', { sensitivity: 'base' })` via a custom `sortData`.)
10. The native `<table>` keeps `role="table"` and header cells get `role="columnheader"`: tables built with real `<table>` elements are accessible by default. (Using `<mat-table>` elements instead of `<table mat-table>` needs those roles added by Material, and gives up native table semantics; prefer the native form.)

### 2.1 How `MatTableDataSource` works inside (read from the installed source, then checked)
> **In one line:** three chained `combineLatest` streams: `(data, filter) -> filtered`, `(filtered, sortChange) -> ordered`, `(ordered, pageChange) -> page slice`, and the table renders the last one.

Real code, `table.mjs` 22.3.2 (shortened):

```js
const filteredData = combineLatest([dataStream, this._filter]).pipe(map(([data]) => this._filterData(data)));
const orderedData  = combineLatest([filteredData, sortChange]).pipe(map(([data]) => this._orderData(data)));
const paginatedData = combineLatest([orderedData, pageChange]).pipe(map(([data]) => this._pageData(data)));
filterPredicate = (data, filter) => {
  const transformedFilter = filter.trim().toLowerCase();
  return Object.values(data).some(value => `${value}`.toLowerCase().includes(transformedFilter));
};
_orderData(data) { return this.sort ? this.sortData(data.slice(), this.sort) : data; }   // sorts a COPY
_pageData(data) { const start = this.paginator.pageIndex * this.paginator.pageSize; return data.slice(start, start + this.paginator.pageSize); }
```

**My hand model and the random check:**

```ts
import { MatTableDataSource } from '@angular/material/table';
import { MatSort } from '@angular/material/sort';
// (sortData sorts the array IN PLACE, so it gets a copy here; the data source itself also passes a copy)
// Hand model of what MatTableDataSource does to the rows: filter -> sort (then the paginator slices)
type Row = Record<string, string | number | null>;
const isNum = (v: unknown) => typeof v === 'number' || (typeof v === 'string' && v.trim() !== '' && !isNaN(Number(v)) && !isNaN(parseFloat(v)));
const accessor = (r: Row, col: string) => { const v = r[col]; return isNum(v) ? Number(v) : v; };
function modelFilter(r: Row, filter: string) {
  const f = filter.trim().toLowerCase();
  return Object.values(r).some((v) => String(v).toLowerCase().includes(f));   // "some field contains the text"
}
function modelSort(rows: Row[], col: string, dir: 'asc' | 'desc' | '') {
  if (!col || dir === '') return rows;
  return [...rows].sort((x, y) => {
    let a = accessor(x, col), b = accessor(y, col);
    if (typeof a !== typeof b) { if (typeof a === 'number') a = a + ''; if (typeof b === 'number') b = b + ''; }
    let res = 0;
    if (a != null && b != null) res = a > b ? 1 : a < b ? -1 : 0; else if (a != null) res = 1; else if (b != null) res = -1;
    return res * (dir === 'asc' ? 1 : -1);
  });
}
const rnd = (n: number) => Math.floor(Math.random() * n);
const word = () => Array.from({ length: 1 + rnd(4) }, () => 'aAbBzZ 9'[rnd(8)]).join('');
let cases = 0, filterMism = 0, sortMism = 0; const examples: string[] = [];
const ds = new MatTableDataSource<Row>([]);
for (let i = 0; i < 4000; i++) {
  const rows: Row[] = Array.from({ length: rnd(8) }, (_, k) => ({ id: k, name: word(), teu: rnd(3) ? rnd(30) : null, code: ['7', '07', 'A1', '', ' 5', '1e2', 'x'][rnd(7)] }));
  const filter = rnd(3) ? word() : '';
  for (const r of rows) if (ds.filterPredicate(r, filter) !== modelFilter(r, filter)) { filterMism++; if (examples.length < 3) examples.push(`filter ${JSON.stringify(filter)} row ${JSON.stringify(r)}`); }
  const col = ['name', 'teu', 'code', ''][rnd(4)], dir = (['asc', 'desc', ''] as const)[rnd(3)];
  const real = ds.sortData([...rows], { active: col, direction: dir } as MatSort).map((r) => r['id']);
  const mine = modelSort(rows, col, dir).map((r) => r['id']);
  if (JSON.stringify(real) !== JSON.stringify(mine)) { sortMism++; if (examples.length < 6) examples.push(`sort ${col} ${dir}: real ${real} mine ${mine} rows ${JSON.stringify(rows.map((r) => r[col]))}`); }
  cases++;
}
console.log(`MatTableDataSource vs hand model: ${cases} random tables, filter mismatches ${filterMism}, sort mismatches ${sortMism}`);
examples.forEach((e) => console.log('  ' + e));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
MatTableDataSource vs hand model: 4000 random tables, filter mismatches 0, sort mismatches 0
```

What the model encodes (and the check confirms): filter = "**any field's text contains** the trimmed, lower-cased filter", so a filter of `null` matches every row that has a `null` field (`${null}` is `"null"`), and a filter of `5` matches IMO numbers *and* TEU values; sort = number-like strings (`'07'`, `' 5'`, `'1e2'`) are compared as numbers, mixed number/string pairs are compared as strings, `null`/`undefined` go first in ascending; `sortData` sorts **in place** (the data source passes it a copy; if you call it yourself, copy first).

**Cost:** every change re-runs the downstream steps: filter O(n × fields), sort O(n log n), page slice O(page size). For 10,000 rows that's fine; for 100,000+ rows or data you can't load at once, do it on the server (practice P1) and/or use virtual scrolling (R28).

**Spring tie-in, server-side paging:** Spring Data's `Pageable` reads `?page=0&size=20&sort=name,desc` and returns `Page<T>` with `content`, `totalElements`. With a server data source, the table shows `rows()` directly, the paginator's `[length]` = `totalElements`, and `sortChange`/`page` events trigger HTTP. Since Spring Data 3.3 the recommended JSON shape is `PagedModel` (`content` + `page.totalElements`) via `@EnableSpringDataWebSupport(pageSerializationMode = VIA_DTO)` (from memory, not run on the box). Agree the shape with the backend.

## 3. Dialogs
> **In one line:** `MatDialog.open(Component, { data })` renders your component in an overlay above the page; the dialog gets input via `MAT_DIALOG_DATA` and returns a result via `dialogRef.close(value)`, which the opener receives from `afterClosed()`.
>
> **Picture:** a bank teller's window opening in front of the queue: you hand a form in (data), the teller hands an answer back (result), and the rest of the hall waits.

**New terms:**
- **Overlay**: a floating layer (`.cdk-overlay-container` at the end of `<body>`) for dialogs, menus, tooltips, so they're never clipped by a parent's `overflow: hidden`.
- **Backdrop**: the dim layer behind a modal; clicking it closes the dialog unless `disableClose: true`.
- **Focus trap**: keeps Tab/Shift+Tab inside the dialog while it's open; focus returns to the opener on close.
- **`role="dialog"` / `role="alertdialog"`**: tells screen readers a dialog opened; `alertdialog` is for urgent confirmations.

```ts
import { Component, inject } from '@angular/core';
import { DOCUMENT } from '@angular/common';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatButtonModule } from '@angular/material/button';
import { firstValueFrom } from 'rxjs';

// A confirm-and-edit dialog: gets data in, returns a result out
export interface RenameData { imo: string; name: string }
@Component({
  selector: 'rename-dialog',
  imports: [MatDialogModule, MatFormFieldModule, MatInputModule, MatButtonModule, ReactiveFormsModule],
  template: `
    <h2 mat-dialog-title>Rename vessel {{ data.imo }}</h2>
    <mat-dialog-content>
      <mat-form-field>
        <mat-label>Vessel name</mat-label>
        <input matInput [formControl]="name" />
        <mat-hint>Upper case, as in the IMO register</mat-hint>
        @if (name.hasError('required')) { <mat-error>Name is required</mat-error> }
        @if (name.hasError('pattern')) { <mat-error>Use capital letters only</mat-error> }
      </mat-form-field>
    </mat-dialog-content>
    <mat-dialog-actions>
      <button mat-button mat-dialog-close>Cancel</button>
      <button mat-flat-button [disabled]="name.invalid" (click)="save()">Save</button>
    </mat-dialog-actions>`,
})
class RenameDialog {
  data = inject<RenameData>(MAT_DIALOG_DATA);
  private ref = inject(MatDialogRef<RenameDialog, string>);
  name = new FormControl(this.data.name, { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[A-Z ]+$/)] });
  save() { this.ref.close(this.name.value); }
}
@Component({ selector: 'app-page', template: `<p>the page behind the dialog</p>` }) class Page {}
TestBed.createComponent(Page);                                  // so <body> has page content next to the overlay
const doc = TestBed.inject(DOCUMENT), dialog = TestBed.inject(MatDialog);
const q = (s: string) => doc.querySelector(s) as HTMLElement | null;
const ref = dialog.open<RenameDialog, RenameData, string>(RenameDialog, { data: { imo: '9300002', name: 'ESSEX' }, width: '400px', disableClose: true, autoFocus: 'first-tabbable' });
TestBed.tick(); await new Promise((r) => setTimeout(r, 0)); TestBed.tick();
const container = q('mat-dialog-container')!;
console.log('dialog in the overlay container:', !!q('.cdk-overlay-container mat-dialog-container'), '| backdrop:', !!q('.cdk-overlay-backdrop'));
console.log('container attrs: role =', container.getAttribute('role'), '| aria-modal =', container.getAttribute('aria-modal'), '| aria-labelledby =', container.getAttribute('aria-labelledby'), '| title id =', q('[mat-dialog-title]')!.id);
const sibs = (Array.from(doc.body.children) as HTMLElement[]).filter((e) => !e.classList.contains('cdk-overlay-container'));
console.log('other <body> children hidden from screen readers:', sibs.map((e) => `<${e.tagName.toLowerCase()}> aria-hidden=${e.getAttribute('aria-hidden')}`).join(', ') || '(none present)');
const input = q('input[matInput]') as HTMLInputElement, saveBtn = () => (Array.from(doc.querySelectorAll('mat-dialog-actions button')) as HTMLButtonElement[])[1];
const describedBy = () => input.getAttribute('aria-describedby') ?? '';
const texts = (ids: string) => ids.split(' ').filter(Boolean).map((id) => doc.getElementById(id)?.textContent?.trim()).join(' + ');
console.log('input value:', input.value, '| aria-describedby ->', texts(describedBy()), '| save disabled:', saveBtn().disabled);
input.value = 'essex 2'; input.dispatchEvent(new Event('input')); input.dispatchEvent(new Event('blur')); TestBed.tick();
console.log("typed 'essex 2' + blur -> aria-invalid:", input.getAttribute('aria-invalid'), '| aria-describedby ->', texts(describedBy()), '| save disabled:', saveBtn().disabled);
input.value = 'ESSEX TWO'; input.dispatchEvent(new Event('input')); TestBed.tick();
console.log("typed 'ESSEX TWO' -> aria-invalid:", input.getAttribute('aria-invalid'), '| save disabled:', saveBtn().disabled);
const result = firstValueFrom(ref.afterClosed());
saveBtn().click(); TestBed.tick();
console.log('afterClosed() result:', JSON.stringify(await result), '| dialogs open now:', dialog.openDialogs.length);
// Cancel path: mat-dialog-close without a value -> undefined
const ref2 = dialog.open(RenameDialog, { data: { imo: '1', name: 'A' } }); TestBed.tick();
const r2 = firstValueFrom(ref2.afterClosed()); (Array.from(doc.querySelectorAll('mat-dialog-actions button')) as HTMLButtonElement[])[0].click(); TestBed.tick();
console.log('Cancel -> result:', JSON.stringify(await r2));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
dialog in the overlay container: true | backdrop: true
container attrs: role = dialog | aria-modal = false | aria-labelledby = mat-mdc-dialog-title-a0 | title id = mat-mdc-dialog-title-a0
other <body> children hidden from screen readers: <div> aria-hidden=null
input value: ESSEX | aria-describedby -> Upper case, as in the IMO register | save disabled: false
typed 'essex 2' + blur -> aria-invalid: true | aria-describedby -> Use capital letters only | save disabled: true
typed 'ESSEX TWO' -> aria-invalid: false | save disabled: false
afterClosed() result: "ESSEX TWO" | dialogs open now: 0
Cancel -> result: ""
```

**Dry run:**
1. `open(...)` -> the dialog lives inside `.cdk-overlay-container` with a backdrop.
2. The container has `role="dialog"`, and `aria-labelledby` points at the `mat-dialog-title` element's generated id, so a screen reader reads "Rename vessel 9300002, dialog". (`aria-labelledby` is filled in after a render tick; see §10.)
3. `aria-modal="false"` (real; the installed source has `ariaModal = false` as the default in both Material and CDK dialog config). Instead of `aria-modal`, the CDK hides everything else from screen readers by setting `aria-hidden="true"` on the overlay container's siblings (`_hideNonDialogContentFromAssistiveTechnology` in the source). **In this server-DOM test the page's `<div>` kept `aria-hidden=null`**: the source only does it after the focus trap reports it's active, and there's no real focus in domino. In a browser it becomes `true` while the dialog is open (from the source, not observed on the box).
4. The `mat-form-field` linked the input to its hint through `aria-describedby`. After typing `essex 2` and blurring, `aria-invalid="true"` and `aria-describedby` now points at the **error** (the hint is swapped out), so a screen reader reads the error when the field is focused. Save is disabled.
5. Typing `ESSEX TWO` -> valid, Save enabled; clicking Save -> `afterClosed()` emits `"ESSEX TWO"`, no dialogs left open.
6. **Cancel gave `""` (empty string), not `undefined`** (real). `<button mat-dialog-close>` with no value binds the attribute's empty string as the result. So `if (result)` works, but `if (result !== undefined)` treats Cancel as a save. Use `[mat-dialog-close]="false"` or map the result explicitly (practice P3 maps everything that isn't `true` to `false`).

**Dialog gotchas:** `disableClose: true` also blocks the Esc key (good for unsaved forms; provide a visible Cancel). Don't pass large mutable objects as `data` and edit them in place: the opener's object changes even on Cancel; copy into a form and return the result. Open dialogs from a service (practice P3) so components don't depend on the dialog's internals.

## 4. Form fields
> **In one line:** `mat-form-field` wraps a `matInput` (or `mat-select`, datepicker...) and adds the label, hint, error messages, prefix/suffix and the outline/fill appearance, wiring the ARIA attributes for you.

What the real run in §3 showed is the important part: Material sets `aria-describedby` (hint, or error when invalid), `aria-invalid`, and associates `mat-label` with the input. Errors show when the control is **invalid and touched** (or the form was submitted), controlled by an `ErrorStateMatcher`; provide a custom one to show errors earlier or later (from memory, not run on the box).

```ts
// show errors as soon as the value is dirty, not only after blur
export class DirtyErrorMatcher implements ErrorStateMatcher {
  isErrorState(c: AbstractControl | null, form: FormGroupDirective | NgForm | null) { return !!(c && c.invalid && (c.dirty || c.touched || form?.submitted)); }
}
// providers: [{ provide: ErrorStateMatcher, useClass: DirtyErrorMatcher }]
```

App-wide defaults: `provideAppInitializer`-free way is `{ provide: MAT_FORM_FIELD_DEFAULT_OPTIONS, useValue: { appearance: 'outline', subscriptSizing: 'dynamic' } }` (from memory, not run on the box).

## 5. Theming (Material 3 tokens, compiled for real)
> **In one line:** one Sass mixin, `mat.theme(...)`, turns a colour palette, a font and a density into ~165 CSS custom properties (`--mat-sys-*`) that every Material component reads; you re-brand by changing the inputs or overriding tokens, never by targeting Material's internal CSS classes.
>
> **Picture:** a paint-by-numbers kit. The components are pre-drawn with numbers (tokens); the theme says which colour each number is.

**New terms:**
- **Palette**: a set of tones of one hue (`mat.$azure-palette`).
- **System tokens** (`--mat-sys-primary`, `--mat-sys-surface`, `--mat-sys-body-large`, `--mat-sys-corner-medium`): the shared design decisions.
- **Component tokens** (`--mat-button-filled-container-color`): per-component values, changed with `mat.<component>-overrides(...)`.
- **`light-dark(a, b)`**: a CSS function that picks `a` in light mode and `b` in dark mode, based on `color-scheme`.

```scss
@use '@angular/material' as mat;

html {
  color-scheme: light dark;            // follow the OS light/dark setting
  @include mat.theme((
    color: (primary: mat.$azure-palette, tertiary: mat.$blue-palette),
    typography: Roboto,
    density: 0,
  ));
}
// override ONE component's tokens without touching its internals
.danger-zone {
  @include mat.button-overrides((filled-container-color: #b3261e, filled-label-text-color: white));
}
```

**Real output (Dart Sass + Tailwind CLI on the box; the script is in the practice file):**

```text
$ sass --load-path=node_modules theme.scss theme.css   (sass 1.109.0 compiled with dart2js 3.14.3)
theme.css: 8564 bytes, 165 distinct --mat-sys-* tokens. A few of them:
  --mat-sys-error: light-dark(#ba1a1a, #ffb4ab);
  --mat-sys-on-primary: light-dark(#ffffff, #002f65);
  --mat-sys-primary: light-dark(#005cbb, #abc7ff);
  --mat-sys-surface: light-dark(#faf9fd, #121316);
  --mat-sys-body-large: 400 1rem / 1.5rem Roboto;
  --mat-sys-corner-medium: 12px;
the .danger-zone override compiled to:
  .danger-zone {
    --mat-button-filled-container-color: #b3261e;
    --mat-button-filled-label-text-color: white;
  }

$ npx @tailwindcss/cli -i styles.css -o out.css   (tailwindcss v4.3.5)
out.css: 9743 bytes
  rounded-xl                 generated
  md:flex                    generated
  dark:bg-slate-900          generated
  bg-green-100               generated
  bg-red-100                 generated
  hover:bg-blue-700          generated
  focus-visible:outline-2    generated
  ms-auto                    generated
  text-red-700               NOT generated
  text-green-700             NOT generated
  bg-brand                   NOT generated
  bg-purple-500              NOT generated
  (--color-brand token present as a CSS variable: 0 line)
```

**Reading the Sass part:**
- 165 distinct `--mat-sys-*` tokens from 10 lines of Sass.
- Every colour token is `light-dark(light, dark)`, and `color-scheme: light dark` makes the browser follow the OS setting. **Dark mode needs no second theme** in Material 3; to force a mode, set `color-scheme: dark` on a container.
- `.danger-zone` override compiled to **two CSS variables**, scoped to that class: any filled button inside a `.danger-zone` element turns red. That's the supported way to customize; selectors like `.mat-mdc-button .mdc-button__label` break on upgrades.
- Your own CSS should use the tokens too: `color: var(--mat-sys-primary)`, so your custom components follow the theme and dark mode.

**Company brand colours:** generate a custom palette with `ng generate @angular/material:theme-color` (from memory, not run on the box), or map brand colours onto tokens with overrides.

## 6. Responsive layout and density
> **In one line:** use CSS (Grid, Flexbox, media/container queries, Tailwind's `md:` prefixes) for layout, CDK `BreakpointObserver` only when TypeScript logic must change (e.g. switch a sidenav from `side` to `over` mode on phones), and `density` to make tables/forms more compact.

```ts
// from memory, not run on the box (BreakpointObserver needs window.matchMedia, which node doesn't have)
private bp = inject(BreakpointObserver);
isHandset = toSignal(this.bp.observe([Breakpoints.Handset]).pipe(map((r) => r.matches)), { initialValue: false });
// template: <mat-sidenav [mode]="isHandset() ? 'over' : 'side'" [opened]="!isHandset()">
```

**Density:** `density: -2` in `mat.theme` makes components shorter (36px fields instead of 56px), useful for data-heavy ops screens like port operations; values go 0 to -5, and very low values may break touch-target size (keep 44–48px for touch, WCAG 2.5.5/2.5.8) (from memory, not run on the box).

**SSR caution:** `BreakpointObserver` on the server always reports "no match", so the server-rendered HTML uses the desktop layout and may "jump" on hydration in a phone browser (R29). Prefer CSS for layout.

## 7. Tailwind CSS v4 (compiled for real)
> **In one line:** you write utility classes in templates; the Tailwind compiler **scans your source files as plain text** and generates CSS only for the class names it finds, so the CSS stays small.
>
> **Picture:** a tailor who only cuts cloth for the garments actually on the order list. If an order says "shirt in some colour, I'll decide later", the tailor can't prepare it.

**New terms:**
- **Utility class**: one small job per class (`p-4` = padding 1rem, `md:flex` = `display:flex` from the `md` breakpoint up).
- **Variants**: prefixes like `hover:`, `focus-visible:`, `md:`, `dark:`.
- **`@theme`** (v4): define design tokens as CSS variables (`--color-brand`) that generate utilities (`bg-brand`).
- **Preflight**: Tailwind's CSS reset (margins to 0, headings unstyled, borders reset). It is part of `@import "tailwindcss"`.
- **Content scanning / `@source`**: where Tailwind looks for class names.

The template and config:

```html
<article class="rounded-xl border border-slate-200 p-4 shadow-sm md:flex md:items-center md:gap-6 dark:bg-slate-900">
  <h3 class="text-lg font-semibold text-slate-900 dark:text-white">{{ vessel.name }}</h3>
  <span class="inline-flex rounded-full px-2 py-0.5 text-xs" [class.bg-green-100]="vessel.active" [class.bg-red-100]="!vessel.active">{{ vessel.flag }}</span>
  <span [class]="'text-' + statusColor + '-700'">built by string concatenation</span>
  <button class="ms-auto rounded-lg bg-blue-600 px-3 py-1.5 text-white hover:bg-blue-700 focus-visible:outline-2">Open</button>
</article>
```

```css
@import "tailwindcss";
@source "./src";
@theme {
  --color-brand: #0b5cad;        /* a design token -> generates bg-brand, text-brand, ... when used */
}
```

The Tailwind part of the real output above shows:
1. Every class written **in full** in the template was generated, including variants (`md:flex`, `dark:bg-slate-900`, `hover:bg-blue-700`, `focus-visible:outline-2`) and those used in Angular class bindings (`[class.bg-green-100]`), because the scanner sees the text `bg-green-100`.
2. **`'text-' + statusColor + '-700'` generated nothing** (`text-red-700`, `text-green-700` NOT generated): the class name only exists at runtime. This is the #1 Tailwind bug in Angular apps: the element simply has no colour. Fix: keep complete class names in the source (a lookup map; practice P4, real fix verified), or safelist them.
3. `bg-brand` NOT generated and even the `--color-brand` variable isn't in the output: nothing used it. Tailwind v4 emits only the theme variables that are used. `bg-purple-500` (control, not in the template) also not generated.
4. The whole CSS was 9,743 bytes for this card.

**Angular setup (v17+ uses esbuild; from memory, not run on the box):** `npm i tailwindcss @tailwindcss/postcss postcss`, add `.postcssrc.json` with `{ "plugins": { "@tailwindcss/postcss": {} } }`, and put `@import "tailwindcss";` in `src/styles.css`. Recent `ng new` versions can also add it for you.

**Material + Tailwind together (common in enterprise):**
- Preflight resets can fight Material styles (e.g. button borders, headings in dialogs). Put Tailwind's layers in order with Material, or import Tailwind without preflight (`@import "tailwindcss/theme"` and `@import "tailwindcss/utilities"`, skipping `preflight`) (from memory, not run on the box).
- Use Tailwind for **layout and spacing** around Material components; don't restyle Material internals with utilities. Map tokens both ways (`@theme { --color-primary: var(--mat-sys-primary); }`) so both follow one theme.

## 8. Accessibility with the CDK
> **In one line:** the CDK's `a11y` package gives you the hard parts of accessibility: live announcements, focus trapping and restoring, keyboard navigation managers, and focus-origin detection (mouse vs keyboard).

```ts
import { DOCUMENT } from '@angular/common';
import { ListKeyManager, LiveAnnouncer } from '@angular/cdk/a11y';

// 1) LiveAnnouncer: tells screen-reader users about changes they can't see (e.g. "3 vessels found")
const announcer = TestBed.inject(LiveAnnouncer), doc = TestBed.inject(DOCUMENT);
await announcer.announce('3 vessels found', 'polite');
const region = doc.querySelector('.cdk-live-announcer-element')!;
console.log('live region:', `aria-live="${region.getAttribute('aria-live')}" aria-atomic="${region.getAttribute('aria-atomic')}"`, '| text:', JSON.stringify(region.textContent));

// 2) ListKeyManager: arrow-key navigation over a list (menus, listboxes, autocomplete); compare with a hand model
interface Item { label: string; disabled?: boolean; getLabel(): string }
const key = (k: string, keyCode: number) => ({ key: k, keyCode, preventDefault() {}, shiftKey: false, altKey: false, ctrlKey: false, metaKey: false } as unknown as KeyboardEvent);
const KEYS = { down: key('ArrowDown', 40), up: key('ArrowUp', 38), home: key('Home', 36), end: key('End', 35) };
function model(items: Item[], active: number, k: keyof typeof KEYS, wrap: boolean, homeEnd: boolean): number {
  const ok = (i: number) => i >= 0 && i < items.length && !items[i].disabled;
  const n = items.length;
  if ((k === 'home' || k === 'end') && !homeEnd) return active;             // Home/End are OFF unless withHomeAndEnd()
  if (k === 'home') { for (let i = 0; i < n; i++) if (ok(i)) return i; return active; }
  if (k === 'end') { for (let i = n - 1; i >= 0; i--) if (ok(i)) return i; return active; }
  if (k === 'up' && active < 0 && wrap) return model(items, active, 'end', wrap, true);   // nothing active + Up in wrap mode -> last item
  const d = k === 'down' ? 1 : -1;
  for (let step = 1; step <= n; step++) {
    let i = active + d * step;
    if (wrap) i = ((i % n) + n) % n; else if (i < 0 || i >= n) return active;
    if (ok(i)) return i;
  }
  return active;
}
let mism = 0, presses = 0; const ex: string[] = [];
for (let r = 0; r < 2000; r++) {
  const items: Item[] = Array.from({ length: 1 + Math.floor(Math.random() * 6) }, (_, i) => ({ label: 'v' + i, disabled: Math.random() < 0.3, getLabel() { return this.label; } }));
  const wrap = Math.random() < 0.5, homeEnd = Math.random() < 0.5; const km = new ListKeyManager<Item>(items); if (wrap) km.withWrap(); if (homeEnd) km.withHomeAndEnd();
  let mine = -1;
  for (let p = 0; p < 12; p++) {
    const k = (['down', 'up', 'home', 'end'] as const)[Math.floor(Math.random() * 4)];
    km.onKeydown(KEYS[k]); mine = model(items, mine, k, wrap, homeEnd); presses++;
    if ((km.activeItemIndex ?? -1) !== mine) { mism++; if (ex.length < 3) ex.push(`${k} wrap=${wrap} homeEnd=${homeEnd} disabled=${items.map((i) => (i.disabled ? 1 : 0)).join('')} real=${km.activeItemIndex} model=${mine}`); mine = km.activeItemIndex ?? -1; }
  }
}
console.log(`ListKeyManager vs hand model: ${presses} key presses on 2000 random lists, mismatches: ${mism}`);
ex.forEach((e) => console.log('  ' + e));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
live region: aria-live="polite" aria-atomic="true" | text: "3 vessels found"
ListKeyManager vs hand model: 24000 key presses on 2000 random lists, mismatches: 0
```

**What it shows:**
1. `LiveAnnouncer.announce('3 vessels found')` writes the text into a hidden element with `aria-live="polite" aria-atomic="true"`: screen readers read it without moving focus. Use it after a search finishes, a row is deleted, a save fails. `'assertive'` interrupts the user: only for errors.
2. `ListKeyManager` implements arrow-key movement over a list, skipping disabled items. Exact behaviour, confirmed by the random check: Down/Up move to the next enabled item; at the ends they **stop** unless you call `withWrap()`; **Home/End do nothing unless you call `withHomeAndEnd()`**; with wrap on and nothing active yet, **Up jumps to the last item**. Use `ActiveDescendantKeyManager` (focus stays in the input, `aria-activedescendant` moves: autocomplete) or `FocusKeyManager` (real focus moves: menus, toolbars).

**Accessibility checklist for every screen (interview-ready):** keyboard can reach and use everything (Tab order, Enter/Space, Esc closes); visible focus (`focus-visible` styles, never `outline: none` without a replacement); labels on every input (`mat-label` or `aria-label`), icons-only buttons get `aria-label`; errors announced (Material does it via `aria-describedby`); colour contrast ≥ 4.5:1 for text (the Material palettes are designed for it); don't rely on colour alone (add an icon/text to the red "stopped" badge); dialogs trap and restore focus; dynamic results announced (`LiveAnnouncer`); test with axe (e.g. `@axe-core/playwright`) and a real screen reader (NVDA on Windows) (tools from memory, not run on the box).

## 9. Common mistakes
1. Assuming the default table sort is case-insensitive (real: `jag arnav` sorted after `MSC GULSUN`).
2. Using `MatTableDataSource` for 100k rows instead of server paging.
3. Reading `afterClosed()` and treating `""` (Cancel with bare `mat-dialog-close`) as a value.
4. Editing the `data` object inside a dialog (changes the opener's object even on Cancel).
5. Styling Material through internal class names instead of tokens/overrides.
6. Building Tailwind class names with string concatenation (real: not generated).
7. Letting Tailwind preflight silently restyle Material components.
8. `outline: none` on focus; icon buttons without `aria-label`.
9. `BreakpointObserver` for pure layout (use CSS); SSR layout jumps.
10. Calling `paginator.firstPage()` on sort change **and** listening to both events: two requests (practice P1 shows the first is cancelled by `switchMap`, but it's still wasted work).

## 10. Fixes made after runs (honest log)
- `a_table`: first run crashed with `r.querySelectorAll is not a function or its return value is not iterable`: spreading a domino `NodeList` with `[...]` doesn't work in the server DOM. Switched to `Array.from(...)` (test-only; browsers support both).
- `b_datasource_random`: the first version passed the same array to the real `sortData` and then to my model. Reading the source showed `sortData` **sorts in place**, so the model was sorting already-sorted data, which weakens the check. Now the real one gets a copy. (Both versions reported 0 mismatches.)
- `c_dialog_form`: `aria-labelledby` first printed as not matching the title id; Material fills it in after a render tick. Added one macrotask wait before reading it. I also added a page component so `<body>` has a sibling to check `aria-hidden` on.
- `d_cdk_a11y`: **my model was wrong twice, and the real library was right.** (1) 6,983 mismatches: I assumed Home/End work by default; they need `withHomeAndEnd()`. (2) After fixing that, 202 mismatches: with wrap on and no active item, Up goes to the **last** item (the source: `this._activeItemIndex() < 0 && this._wrap ? this.setLastItemActive() : this._setActiveItemByDelta(-1)`); my model went to the second-last. After both fixes: 0 mismatches on 24,000 presses.
- R26 practice P1: the first run crashed with `Cannot flush a cancelled request`, which revealed the double-request behaviour now explained in P1; the test then also had to read `cancelled` before flushing, because a completed request also reports `cancelled: true` afterwards.

## 11. Interview questions
1. **Material vs CDK?** Material = styled components (M3); CDK = unstyled behaviours (overlay, a11y, drag-drop, virtual scroll, table base) for your own design system.
2. **How does `MatTableDataSource` filter/sort/page?** Chained `combineLatest`: filter (any field contains, lower-cased) -> sort (copy, number-aware) -> slice by page; customize with `filterPredicate`, `sortingDataAccessor`, `sortData`.
3. **Client vs server-side table?** Client for up to a few thousand rows; server (Spring `Pageable`) beyond that or when data changes often; the paginator's `length` comes from `totalElements`.
4. **How do you pass data in and out of a dialog?** `MAT_DIALOG_DATA` in, `dialogRef.close(result)` out, `afterClosed()` in the opener; wrap in a service; copy data.
5. **How does Material theming work in v19+?** `mat.theme()` generates `--mat-sys-*` tokens; `light-dark()` for dark mode; component `*-overrides` mixins; no internal selectors.
6. **What does Material do for accessibility?** Roles (`dialog`, `columnheader`), `aria-sort`, `aria-describedby`/`aria-invalid` on form fields, focus trap/restore in dialogs, hiding the background from screen readers; you still own labels, contrast, focus styles.
7. **Why does a Tailwind class sometimes not apply?** It isn't written in full in a scanned file (dynamic string), or the file isn't in `@source`; or preflight/specificity conflicts.
8. **Tailwind v4 vs v3?** CSS-first config (`@import "tailwindcss"`, `@theme`, `@source`) instead of `tailwind.config.js`; automatic content detection; only used theme variables are emitted.
9. **What are `aria-live` regions?** Elements whose changes screen readers announce; CDK `LiveAnnouncer` manages one.
10. **How do you make a custom listbox keyboard-accessible?** `ActiveDescendantKeyManager`/`FocusKeyManager` with `withWrap`, `withHomeAndEnd`, `withTypeAhead`; roles `listbox`/`option`; `aria-activedescendant`.

## 12. Scenario questions
1. **"Users say the vessel list sorts wrongly: small-letter names go last."** -> Default code-point comparison; custom `sortingDataAccessor` (lower-case) or `localeCompare` in `sortData`.
2. **"The booking table with 250,000 rows freezes."** -> Server-side paging/sorting/filtering with Spring `Pageable`, debounce the filter, maybe virtual scroll (R28).
3. **"After Cancel, the vessel name changed anyway."** -> The dialog edited the `data` object directly; copy it into a form and return a result.
4. **"Company rebrand: change all blue to our green."** -> Change the theme palette / token overrides in one Sass file; no component changes. Custom components already use `var(--mat-sys-primary)`.
5. **"Status badge colours don't show in production."** -> Dynamic Tailwind class names; use a full-name map (P4).
6. **"Audit says our dialogs aren't announced and errors aren't read."** -> Give dialogs a `mat-dialog-title` (for `aria-labelledby`) or `ariaLabel`; use `mat-error` inside `mat-form-field`; announce async results with `LiveAnnouncer`.
7. **"Material buttons look broken after adding Tailwind."** -> Preflight reset; adjust layer order or skip preflight.

## 13. Revision summary
- Material = styled M3 components; CDK = behaviours; Tailwind = utilities. Mix carefully.
- `MatTableDataSource`: filter (any field contains) -> sort (number-aware, code-point strings, copy) -> page; model matched on 4,000 random tables. Default sort is case-sensitive (real).
- Server paging: `?page&size&sort=name,desc` <-> Spring `Pageable`; `length` = `totalElements`.
- Dialog: `MAT_DIALOG_DATA` in, `close(result)` out; real: role `dialog`, `aria-labelledby` = title, `aria-modal=false` + background `aria-hidden`; bare `mat-dialog-close` returns `""`.
- Form field: hint/error via `aria-describedby`, `aria-invalid` (real).
- Theme: `mat.theme()` -> 165 `--mat-sys-*` tokens (real), `light-dark()` dark mode, `*-overrides` per component.
- Tailwind v4: only full class names in scanned files are generated (real: concatenated names missing); `@theme` tokens; watch preflight.
- A11y: `LiveAnnouncer`, key managers (`withWrap`, `withHomeAndEnd`; real behaviour confirmed), focus, labels, contrast.

Practice: [day-R26-practice.md](day-R26-practice.md).
