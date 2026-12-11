# Fullstack Roadmap Day R23: Angular Forms (Template-Driven, Typed Reactive, Validators, FormArray, ControlValueAccessor, Form Events, Signal Forms)

**Goal:** build any business form (booking, crew list, login) correctly the first time. Know which forms API to pick, how validation really works (sync, cross-field, async), how to make your own input component work with `formControlName`, and what the new **Signal Forms** in Angular 22 change.

**Plan position:** Month 4, Angular day 8. Uses R18 (signals), R19 (DI: `NG_VALUE_ACCESSOR` is a multi-provider) and R20/R21 (`valueChanges` is an Observable).

**How this note was verified:** real `@angular/forms` 22.3.2, compiled with `ngc` (strict templates) and run in node v24.22.1 in `TestBed` on the server testing platform. Typing was simulated by setting `input.value` and dispatching real `input`/`blur` events, exactly what a browser does after a key press. A 40-line mini `FormControl` was cross-checked against the real one on 12,000 random operations (0 mismatches). **One test-only workaround is disclosed in §8:** the server DOM (domino) has no `input.valueAsNumber`, so the Signal Forms test adds a 2-line polyfill for number inputs; a real browser has it. Anything not run says **from memory, not run on the box**.

---

## 1. The three ways to build forms
> **In one line:** template-driven forms put the form logic in the HTML (`ngModel`); reactive forms put it in TypeScript (`FormGroup`/`FormControl`); Signal Forms (new, public API in v22) build the form from a `signal()` model plus a schema of rules.
>
> **Picture:** three ways to run a shop counter. Template-driven: the cashier keeps everything in their head (quick for a small shop). Reactive: a written ledger with every rule spelled out (best for a big shop with audits). Signal Forms: the ledger *is* the stock itself; change one, the other changes instantly.

**New terms:**
- **Form control**: one field's state: value, validity, errors, touched (was blurred), dirty (changed by the user), disabled.
- **Validator**: a function `control -> errors object | null`. `null` means valid.
- **Status**: `VALID`, `INVALID`, `PENDING` (an async validator is running) or `DISABLED`.
- **Value accessor** (`ControlValueAccessor`, CVA): the adapter between a form control and a DOM element or component. Every `<input>` with `ngModel`/`formControlName` gets one.

| | Template-driven | Reactive (typed) | Signal Forms (v22) |
|---|---|---|---|
| Import | `FormsModule` | `ReactiveFormsModule` | `FormField` from `@angular/forms/signals` |
| Source of truth | component fields via `[(ngModel)]` | the `FormGroup` object | your `signal()` model |
| Validation | attributes (`required`, `minlength`) | `Validators.*` functions | schema functions (`required(p.x)`) |
| Testing without DOM | hard | easy (plain TS objects) | easy (signals) |
| Dynamic fields | awkward | `FormArray` | arrays in the model + `applyEach` |
| Use when | login, small search forms | most enterprise forms today, existing code | new code on v22+ (team decision; it's new) |

**Spring tie-in:** validators are Angular's Bean Validation (`@NotBlank`, `@Size`, `@Pattern`). Cross-field validators are like a class-level constraint (`@ValidDateRange` on the DTO). **The server must validate again**: client validation is for UX only, since anyone can send a request with curl.

## 2. Template-driven forms
> **In one line:** add `FormsModule`, put `name` + `[(ngModel)]` on each input, and Angular creates the controls for you behind the scenes.
>
> **Picture:** writing on a pre-printed form: the form exists because you wrote on it.

```ts
import { Component, ViewChild } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { JsonPipe } from '@angular/common';
@Component({
  selector: 'login-form', imports: [FormsModule, JsonPipe],
  template: `
  <form #f="ngForm" (ngSubmit)="save(f)">
    <input name="email" [(ngModel)]="email" required email #e="ngModel" />
    @if (e.invalid && e.touched) { <small>{{ e.errors | json }}</small> }
    <input name="password" [(ngModel)]="password" required minlength="8" />
    <button [disabled]="f.invalid">Login</button>
  </form>`,
})
class LoginForm { email = ''; password = ''; saved: unknown = null; @ViewChild('f') form!: NgForm; save(f: NgForm) { this.saved = f.value; } }
const f = TestBed.createComponent(LoginForm); await f.whenStable();
const el = f.nativeElement as HTMLElement; const [email, pw] = Array.from(el.querySelectorAll('input')); const btn = el.querySelector('button')!;
const state = (label: string) => {
  const c = f.componentInstance.form.controls;
  console.log(label.padEnd(26), `form.valid=${f.componentInstance.form.valid}`, `button disabled=${btn.disabled}`, `| email classes: ${email.className}`, '| errors', JSON.stringify(c['email']?.errors), JSON.stringify(c['password']?.errors));
};
state('initial');
email.value = 'vicky@'; email.dispatchEvent(new Event('input')); email.dispatchEvent(new Event('blur')); await f.whenStable();
state('typed "vicky@" + blur'); console.log('   error text shown:', el.querySelector('small')?.textContent);
email.value = 'vicky@solverminds.com'; email.dispatchEvent(new Event('input')); pw.value = 'short'; pw.dispatchEvent(new Event('input')); await f.whenStable();
state('good email, pw "short"');
pw.value = 'longenough1'; pw.dispatchEvent(new Event('input')); await f.whenStable(); state('pw ok');
console.log('component fields (two-way):', f.componentInstance.email, f.componentInstance.password);
el.querySelector('form')!.dispatchEvent(new Event('submit')); await f.whenStable(); console.log('ngSubmit value:', JSON.stringify(f.componentInstance.saved));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial                    form.valid=false button disabled=true | email classes: ng-untouched ng-pristine ng-invalid | errors {"required":true} {"required":true}
typed "vicky@" + blur      form.valid=false button disabled=true | email classes: ng-invalid ng-touched ng-dirty | errors {"email":true} {"required":true}
   error text shown: {
  "email": true
}
good email, pw "short"     form.valid=false button disabled=true | email classes: ng-touched ng-dirty ng-valid | errors null {"minlength":{"requiredLength":8,"actualLength":5}}
pw ok                      form.valid=true button disabled=false | email classes: ng-touched ng-dirty ng-valid | errors null null
component fields (two-way): vicky@solverminds.com longenough1
ngSubmit value: {"email":"vicky@solverminds.com","password":"longenough1"}
```

**Dry run:**
1. `<form>` gets an `NgForm` directive automatically. Each `ngModel` with a `name` registers a `FormControl` inside it under that name. **No `name` = error** (from memory, not run on the box: NG01352 "name attribute must be set").
2. Initial: both fields have `required` errors, so `f.invalid` is true and the button is disabled. CSS classes `ng-untouched ng-pristine ng-invalid` are added for styling.
3. Typing `vicky@` + blur -> `ng-dirty ng-touched`, error `{email: true}`. The message shows only because of `e.invalid && e.touched` (don't shout at a user before they've touched the field).
4. Once both fields are valid -> `form.valid=true`, button enabled. Two-way binding wrote the values back to the component fields.
5. `(ngSubmit)` fires on submit with `f.value`.

**Cost / gotcha:** `ngModel` updates the control **asynchronously** (one microtask later), which is why the test awaits `whenStable()`. Reading `form.value` in the same tick right after creating the component can give stale values (from memory, not run on the box, except that the awaits were needed here).

## 3. Reactive forms, strictly typed
> **In one line:** you create the `FormGroup` tree in TypeScript, bind it with `[formGroup]` + `formControlName`, and TypeScript knows the exact type of every value.
>
> **Picture:** an Excel sheet with typed columns: you can't put text in the "containers" number column.

```ts
import { FormBuilder, FormControl, FormGroup, Validators } from '@angular/forms';
import { TestBed } from '@angular/core/testing';
// FormBuilder needs DI only for convenience; `new FormControl` works anywhere (plain TS, no TestBed needed)
const fb = new FormBuilder();
const booking = fb.nonNullable.group({
  bookingNo: ['BKG-1', [Validators.required, Validators.pattern(/^BKG-\d+$/)]],
  containers: [1, [Validators.min(1), Validators.max(50)]],
  shipper: fb.nonNullable.group({ name: ['', Validators.required], country: ['IN'] }),
});
const show = (l: string) => console.log(l.padEnd(30), JSON.stringify(booking.value), '| raw', JSON.stringify(booking.getRawValue()), '|', booking.status);
show('initial');
booking.patchValue({ containers: 60, shipper: { name: 'Acme' } }); show('patchValue (partial ok)');
console.log('   containers errors:', JSON.stringify(booking.controls.containers.errors));
try { booking.setValue({ bookingNo: 'BKG-2', containers: 2 } as any); } catch (e: any) { console.log('setValue missing key ->', e.message.split('\n')[0]); }
booking.controls.shipper.controls.country.disable(); show('country disabled');
booking.reset(); show('reset() nonNullable');
const loose = new FormGroup({ name: new FormControl('Acme') }); loose.reset(); console.log('reset() normal control ->', JSON.stringify(loose.value), '(type is string | null)');
const c = new FormControl('x', { nonNullable: true, validators: Validators.minLength(3), updateOn: 'blur' });
console.log('updateOn blur control: value', c.value, 'valid', c.valid, 'errors', JSON.stringify(c.errors));
booking.controls.bookingNo.setValue('bad'); console.log('pattern error:', JSON.stringify(booking.controls.bookingNo.errors));
console.log('touched before markAllAsTouched:', booking.controls.shipper.controls.name.touched); booking.markAllAsTouched(); console.log('after:', booking.controls.shipper.controls.name.touched);
void TestBed;
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial                        {"bookingNo":"BKG-1","containers":1,"shipper":{"name":"","country":"IN"}} | raw {"bookingNo":"BKG-1","containers":1,"shipper":{"name":"","country":"IN"}} | INVALID
patchValue (partial ok)        {"bookingNo":"BKG-1","containers":60,"shipper":{"name":"Acme","country":"IN"}} | raw {"bookingNo":"BKG-1","containers":60,"shipper":{"name":"Acme","country":"IN"}} | INVALID
   containers errors: {"max":{"max":50,"actual":60}}
setValue missing key -> NG01002: Must supply a value for form control with name: 'shipper'. Find more at https://v22.angular.dev/errors/NG01002
country disabled               {"bookingNo":"BKG-1","containers":60,"shipper":{"name":"Acme"}} | raw {"bookingNo":"BKG-1","containers":60,"shipper":{"name":"Acme","country":"IN"}} | INVALID
reset() nonNullable            {"bookingNo":"BKG-1","containers":1,"shipper":{"name":""}} | raw {"bookingNo":"BKG-1","containers":1,"shipper":{"name":"","country":"IN"}} | INVALID
reset() normal control -> {"name":null} (type is string | null)
updateOn blur control: value x valid false errors {"minlength":{"requiredLength":3,"actualLength":1}}
pattern error: {"pattern":{"requiredPattern":"/^BKG-\\d+$/","actualValue":"bad"}}
touched before markAllAsTouched: false
after: true
```

**What the real run shows:**
- `fb.nonNullable.group(...)` -> every control is `FormControl<string>`/`FormControl<number>` (not `| null`), and **`reset()` goes back to the initial value**. A normal `new FormControl('Acme')` resets to **`null`** (real output above) and its type is `string | null`.
- `patchValue` accepts a partial object. `setValue` requires **every** key; the real error is `NG01002: Must supply a value for form control with name: 'shipper'`.
- **Disabled controls are left out of `.value`** (`country` vanished) but are in `getRawValue()`. Classic bug: the backend DTO misses a field because the form disabled it. Use `getRawValue()` when you send the whole object.
- `updateOn: 'blur'` validates and updates only on blur (fewer validator runs on a big form; from memory, not run on the box: the DOM part).
- `markAllAsTouched()` on submit shows all error messages at once.

The compiler catches mistakes:

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r23/b_typed.err.ts:3:26 - error TS2345: Argument of type 'number' is not assignable to parameter of type 'string'.

3 g.controls.name.setValue(5);                 // number into a string control
                           ~
t/r23/b_typed.err.ts:4:7 - error TS2322: Type 'string | undefined' is not assignable to type 'string'.
  Type 'undefined' is not assignable to type 'string'.

4 const n: string = g.value.name;              // value fields are optional (disabled controls are left out)
        ~
t/r23/b_typed.err.ts:5:7 - error TS2322: Type 'number | null' is not assignable to type 'number'.
  Type 'null' is not assignable to type 'number'.

5 const q: number = g.getRawValue().qty;       // qty is number | null (not nonNullable)
        ~
t/r23/b_typed.err.ts:6:12 - error TS2339: Property 'nmae' does not exist on type '{ name: FormControl<string>; qty: FormControl<number | null>; }'.

6 g.controls.nmae;                             // typo is caught
             ~~~~
```

`g.value.name` is `string | undefined` (not `string`) **because** a disabled control drops out of `value`. That's honest typing, not a bug.

### 3.1 What a FormControl really is (simple equivalent, cross-checked)
```ts
import { FormControl, Validators, ValidatorFn } from '@angular/forms';
// What a FormControl really is: a value + validators -> errors -> status, plus "touched/dirty" flags and change streams.
type Errors = Record<string, unknown> | null;
type MiniValidator = (v: string) => Errors;
class MiniControl {
  value: string; errors: Errors = null; status: 'VALID' | 'INVALID' | 'DISABLED' = 'VALID'; dirty = false; touched = false;
  changes: string[] = [];                                         // stands in for valueChanges (a Subject in the real one)
  constructor(private initial: string, private validators: MiniValidator[]) { this.value = initial; this.run(); }
  private run() {                                                 // updateValueAndValidity(), minus async validators and parents
    if (this.status === 'DISABLED') { this.errors = null; return; }
    const merged = this.validators.map((v) => v(this.value)).filter(Boolean).reduce<Record<string, unknown> | null>((a, e) => ({ ...(a ?? {}), ...e! }), null);
    this.errors = merged; this.status = merged ? 'INVALID' : 'VALID';
  }
  setValue(v: string) { this.value = v; this.run(); this.changes.push(v); }               // programmatic: does NOT mark dirty
  userTypes(v: string) { this.setValue(v); this.dirty = true; }                           // what the DOM accessor does
  disable() { this.status = 'DISABLED'; this.run(); this.changes.push(this.value); }
  enable() { this.status = 'VALID'; this.run(); this.changes.push(this.value); }
  reset() { this.value = this.initial; this.dirty = false; this.touched = false; this.run(); this.changes.push(this.value); }
}
const req: MiniValidator = (v) => (v === '' ? { required: true } : null);
const minLen = (n: number): MiniValidator => (v) => (v.length > 0 && v.length < n ? { minlength: { requiredLength: n, actualLength: v.length } } : null);
const pat: MiniValidator = (v) => (v !== '' && !/^[A-Z]+$/.test(v) ? { pattern: { requiredPattern: '/^[A-Z]+$/', actualValue: v } } : null);
let seed = 3; const R = (n: number) => (seed = (seed * 48271) % 2147483647) % n;
const words = ['', 'A', 'AB', 'ABC', 'abc', 'ABCD', 'x1', 'MAA', 'INMAA'];
let mism = 0; let ops = 0;
for (let t = 0; t < 1000; t++) {
  const init = words[R(words.length)];
  const real = new FormControl(init, { nonNullable: true, validators: [Validators.required, Validators.minLength(3), Validators.pattern(/^[A-Z]+$/)] as ValidatorFn[] });
  const mini = new MiniControl(init, [req, minLen(3), pat]);
  const realChanges: string[] = []; real.valueChanges.subscribe((v) => realChanges.push(v));
  for (let k = 0; k < 12; k++, ops++) {
    const op = R(5); const w = words[R(words.length)];
    if (op === 0) { real.setValue(w); mini.setValue(w); }
    else if (op === 1) { real.setValue(w); real.markAsDirty(); mini.userTypes(w); }
    else if (op === 2) { real.disable(); mini.disable(); }
    else if (op === 3) { real.enable(); mini.enable(); }
    else { real.reset(); mini.reset(); }
    const a = JSON.stringify([real.value, real.status, real.errors, real.dirty, realChanges]);
    const b = JSON.stringify([mini.value, mini.status, mini.errors, mini.dirty, mini.changes]);
    if (a !== b) { if (mism++ < 3) console.log('MISMATCH op', op, w, '\n real', a, '\n mini', b); }
  }
}
console.log(`mini FormControl vs real FormControl: 1000 random controls, ${ops} ops, mismatches ${mism}`);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
mini FormControl vs real FormControl: 1000 random controls, 12000 ops, mismatches 0
```

**Takeaways from the model (all matched the real class on 12,000 random operations):**
- Every `setValue` re-runs **all** validators, merges their error objects, and sets the status. Cost: O(number of validators) per change, and a parent group re-computes its status from its children, so one keystroke walks up the tree (O(depth)).
- Validators are skipped when the control is disabled (`errors = null`, status `DISABLED`).
- `setValue` from code does **not** mark dirty; only user input (the value accessor) does. "Dirty" means "the user changed it".
- `valueChanges` fires on `disable()`/`enable()`/`reset()` too, not only on typing.

## 4. Validators: built-in, custom, cross-field, async
> **In one line:** a validator is a pure function returning `null` (fine) or an errors object; put field rules on the control, rules comparing fields on the group, and server checks in async validators.
>
> **Picture:** airport checks. Each bag is checked alone (sync validator), the boarding pass is checked against the passport (cross-field), and the no-fly list is checked by calling HQ (async).

Built-ins: `Validators.required`, `requiredTrue` (checkboxes), `email`, `min`, `max`, `minLength`, `maxLength`, `pattern`, `nullValidator`, `compose`.

```ts
import { AbstractControl, AsyncValidatorFn, FormControl, FormGroup, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';
import { map, timer, first, switchMap, of } from 'rxjs';
// 1) sync validator: IMO number check digit. IMO 9321483: 9*7+3*6+2*5+1*4+4*3+8*2 = 123 -> last digit 3 must equal 123 % 10
export const imoValidator: ValidatorFn = (c: AbstractControl): ValidationErrors | null => {
  const v = String(c.value ?? '').replace(/^IMO\s?/i, '');
  if (!v) return null;                                     // leave "empty" to Validators.required (compose small validators)
  if (!/^\d{7}$/.test(v)) return { imo: { reason: 'format' } };
  const sum = [...v.slice(0, 6)].reduce((s, d, i) => s + Number(d) * (7 - i), 0);
  return sum % 10 === Number(v[6]) ? null : { imo: { reason: 'checkDigit', expected: sum % 10 } };
};
// 2) cross-field validator on the GROUP: ETD must be before ETA
export const etdBeforeEta: ValidatorFn = (g: AbstractControl) => {
  const { etd, eta } = g.value as { etd?: string; eta?: string };
  return etd && eta && etd >= eta ? { etdAfterEta: { etd, eta } } : null;
};
// 3) async validator: "booking number already used?" (fake server, 30 ms)
const taken = new Set(['BKG-100']); let calls = 0;
export const uniqueBooking: AsyncValidatorFn = (c) => timer(20).pipe(               // debounce-ish: wait before calling
  switchMap(() => { calls++; return of(taken.has(c.value)).pipe(switchMap((t) => timer(30).pipe(map(() => (t ? { taken: true } : null))))); }), first());
for (const v of ['9321483', 'IMO 9321483', '9321484', '93214', '']) console.log(`imo ${JSON.stringify(v).padEnd(14)} ->`, JSON.stringify(imoValidator(new FormControl(v))));
const voyage = new FormGroup({ etd: new FormControl('2026-12-20'), eta: new FormControl('2026-12-10') }, { validators: etdBeforeEta });
console.log('group errors:', JSON.stringify(voyage.errors), '| etd control errors:', voyage.controls.etd.errors, '(cross-field errors live on the group)');
const bk = new FormControl('BKG-100', { validators: Validators.required, asyncValidators: uniqueBooking });
console.log('t=0 status', bk.status, 'pending', bk.pending);
await new Promise((r) => setTimeout(r, 70)); console.log('t=70 status', bk.status, JSON.stringify(bk.errors), 'server calls', calls);
bk.setValue('BKG-1'); bk.setValue('BKG-10'); bk.setValue('BKG-101');                // fast typing: earlier async checks are cancelled
await new Promise((r) => setTimeout(r, 70)); console.log('after 3 fast edits: status', bk.status, 'server calls', calls, '(only 1 more: the 20 ms wait was unsubscribed twice)');
bk.setValue(''); console.log('empty value: status', bk.status, JSON.stringify(bk.errors), '-> async validators are skipped when sync ones fail');
// random check: the check-digit rule vs a direct formula on 5000 random 7-digit numbers
let mism = 0; let seed = 7; const R = (n: number) => (seed = (seed * 48271) % 2147483647) % n;
for (let i = 0; i < 5000; i++) { const s = String(1000000 + R(9000000)); const d = s.split('').map(Number); const ok = (d[0]*7+d[1]*6+d[2]*5+d[3]*4+d[4]*3+d[5]*2) % 10 === d[6];
  if ((imoValidator(new FormControl(s)) === null) !== ok) mism++; }
console.log('5000 random IMO numbers vs direct formula: mismatches', mism);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
imo "9321483"      -> null
imo "IMO 9321483"  -> null
imo "9321484"      -> {"imo":{"reason":"checkDigit","expected":3}}
imo "93214"        -> {"imo":{"reason":"format"}}
imo ""             -> null
group errors: {"etdAfterEta":{"etd":"2026-12-20","eta":"2026-12-10"}} | etd control errors: null (cross-field errors live on the group)
t=0 status PENDING pending true
t=70 status INVALID {"taken":true} server calls 1
after 3 fast edits: status VALID server calls 2 (only 1 more: the 20 ms wait was unsubscribed twice)
empty value: status INVALID {"required":true} -> async validators are skipped when sync ones fail
5000 random IMO numbers vs direct formula: mismatches 0
```

**Dry run:**
1. **IMO check digit:** `9321483` -> 9x7+3x6+2x5+1x4+4x3+8x2 = 123, last digit 3 -> valid. `9321484` -> `{imo: {reason: 'checkDigit', expected: 3}}`. Empty -> `null`: let `Validators.required` handle "empty", so each validator does one job and the messages stay precise. Random check: 5,000 random numbers vs the direct formula, 0 mismatches.
2. **Cross-field:** the error sits on the **group** (`voyage.errors`), not on `etd`. In the template, show it with `voyage.hasError('etdAfterEta')`.
3. **Async:** status `PENDING` while waiting, then `INVALID {taken: true}`. Three fast edits caused only **one** more server call: when the value changes, Angular **unsubscribes** the previous async validator Observable (switchMap-like), so the `timer(20)` acts as a debounce. Always add that wait, or every keystroke hits the server.
4. **Async validators run only after all sync validators pass** (real: empty value -> `required` error and no server call).

**Mistake:** an async validator Observable that never completes (for example `valueChanges` without `first()`) keeps the control `PENDING` forever (from memory, not run on the box).

## 5. FormArray: dynamic rows
> **In one line:** a `FormArray` is a list of controls or groups you can push to and remove from at runtime, with validators on the whole list.
>
> **Picture:** a crew list on a clipboard: add a line, cross one out, and the "exactly one captain" rule is checked on the whole page.

```ts
import { Component, inject } from '@angular/core';
import { AbstractControl, FormArray, FormBuilder, ReactiveFormsModule, ValidatorFn, Validators } from '@angular/forms';
// array-level rule: exactly one MASTER in the crew list
const exactlyOneMaster: ValidatorFn = (a: AbstractControl) => {
  const n = (a as FormArray).controls.filter((c) => c.value.rank === 'MASTER').length;
  return n === 1 ? null : { masters: { count: n } };
};
@Component({
  selector: 'crew-form', imports: [ReactiveFormsModule],
  template: `
  <form [formGroup]="form">
    <div formArrayName="crew">
      @for (row of crew.controls; track row; let i = $index) {
        <div [formGroupName]="i"><input formControlName="name" /><input formControlName="rank" /><button type="button" (click)="remove(i)">x</button></div>
      }
    </div>
    @if (crew.errors?.['masters']; as m) { <p>Need exactly one MASTER (have {{ m.count }})</p> }
  </form>`,
})
class CrewForm {
  private fb = inject(FormBuilder).nonNullable;
  form = this.fb.group({ crew: this.fb.array([this.row('Ravi', 'MASTER')], exactlyOneMaster) });
  get crew() { return this.form.controls.crew; }
  row(name = '', rank = 'AB') { return this.fb.group({ name: [name, Validators.required], rank: [rank] }); }
  add(name: string, rank: string) { this.crew.push(this.row(name, rank)); }
  remove(i: number) { this.crew.removeAt(i); }
}
const f = TestBed.createComponent(CrewForm); await f.whenStable(); const c = f.componentInstance; const el = f.nativeElement as HTMLElement;
const show = (l: string) => console.log(l.padEnd(24), JSON.stringify(c.form.value.crew), c.form.status, '| rows in DOM:', el.querySelectorAll('[formgroupname], div > div').length, '| msg:', el.querySelector('p')?.textContent?.trim() ?? '-');
show('initial');
c.add('Arun', 'MASTER'); await f.whenStable(); show('add second MASTER');
const inputs = el.querySelectorAll('input'); (inputs[3] as HTMLInputElement).value = 'CHIEF_OFFICER'; inputs[3].dispatchEvent(new Event('input')); await f.whenStable(); show('typed rank in row 2');
c.add('', 'AB'); await f.whenStable(); show('add empty row');
(el.querySelectorAll('button')[2] as HTMLButtonElement).click(); await f.whenStable(); show('click x on row 3');
console.log('DOM input values now:', Array.from(el.querySelectorAll('input')).map((i) => (i as HTMLInputElement).value).join(','));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial                  [{"name":"Ravi","rank":"MASTER"}] VALID | rows in DOM: 1 | msg: -
add second MASTER        [{"name":"Ravi","rank":"MASTER"},{"name":"Arun","rank":"MASTER"}] INVALID | rows in DOM: 2 | msg: Need exactly one MASTER (have 2)
typed rank in row 2      [{"name":"Ravi","rank":"MASTER"},{"name":"Arun","rank":"CHIEF_OFFICER"}] VALID | rows in DOM: 2 | msg: -
add empty row            [{"name":"Ravi","rank":"MASTER"},{"name":"Arun","rank":"CHIEF_OFFICER"},{"name":"","rank":"AB"}] INVALID | rows in DOM: 3 | msg: -
click x on row 3         [{"name":"Ravi","rank":"MASTER"},{"name":"Arun","rank":"CHIEF_OFFICER"}] VALID | rows in DOM: 2 | msg: -
DOM input values now: Ravi,MASTER,Arun,CHIEF_OFFICER
```

**Notes:**
- Template nesting mirrors the tree: `[formGroup]` -> `formArrayName="crew"` -> `[formGroupName]="i"` -> `formControlName`.
- `track row` (the control object), **not** `track $index`: after `removeAt`, index tracking would reuse the wrong DOM rows (R18's `track` lesson). The real DOM values after removal are correct.
- The array-level validator saw both MASTER rows and the message appeared, then disappeared after the rank was changed by typing.

## 6. ControlValueAccessor: your own input works with forms
> **In one line:** implement 4 methods (`writeValue`, `registerOnChange`, `registerOnTouched`, `setDisabledState`) and provide `NG_VALUE_ACCESSOR`, and your component works with `formControl`, `formControlName` and `ngModel` like a native input.
>
> **Picture:** a universal power adapter: the form only knows the standard socket; the adapter converts it to your special plug.

```ts
import { Component, forwardRef, signal } from '@angular/core';
import { ControlValueAccessor, FormControl, NG_VALUE_ACCESSOR, ReactiveFormsModule, Validators } from '@angular/forms';
// A reusable "container number" input: shows 4 letters + 7 digits, stores UPPERCASE without spaces
@Component({
  selector: 'container-no-input',
  template: `<input [value]="display()" [disabled]="disabled()" (input)="onInput($any($event.target).value)" (blur)="onTouched()" />`,
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => ContainerNoInput), multi: true }],
})
class ContainerNoInput implements ControlValueAccessor {
  display = signal(''); disabled = signal(false); log: string[] = [];
  private onChange: (v: string) => void = () => {}; onTouched: () => void = () => {};
  writeValue(v: string | null) { this.log.push(`writeValue(${JSON.stringify(v)})`); this.display.set(this.format(v ?? '')); }    // model -> view
  registerOnChange(fn: (v: string) => void) { this.log.push('registerOnChange'); this.onChange = fn; }                          // view -> model
  registerOnTouched(fn: () => void) { this.log.push('registerOnTouched'); this.onTouched = fn; }
  setDisabledState(d: boolean) { this.log.push(`setDisabledState(${d})`); this.disabled.set(d); }
  onInput(raw: string) { const clean = raw.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 11); this.display.set(this.format(clean)); this.onChange(clean); }
  private format(v: string) { return v.length > 4 ? v.slice(0, 4) + ' ' + v.slice(4) : v; }
}
@Component({ selector: 'host-cmp', imports: [ReactiveFormsModule, ContainerNoInput], template: `<container-no-input [formControl]="ctrl" />` })
class Host { ctrl = new FormControl('MSCU1234567', { nonNullable: true, validators: [Validators.pattern(/^[A-Z]{4}\d{7}$/)] }); }
const f = TestBed.createComponent(Host); await f.whenStable();
const cva = f.debugElement.children[0].componentInstance as ContainerNoInput; const input = (f.nativeElement as HTMLElement).querySelector('input')!;
console.log('setup calls:', cva.log.join(', ')); console.log('shown:', JSON.stringify(input.value));
input.value = 'tcnu 98-7654 3'; input.dispatchEvent(new Event('input')); await f.whenStable();
console.log('user typed "tcnu 98-7654 3" -> control value', JSON.stringify(f.componentInstance.ctrl.value), 'shown', JSON.stringify(input.value), 'valid', f.componentInstance.ctrl.valid, 'touched', f.componentInstance.ctrl.touched);
input.dispatchEvent(new Event('blur')); console.log('after blur touched:', f.componentInstance.ctrl.touched);
f.componentInstance.ctrl.setValue('ABCD7654321'); await f.whenStable(); console.log('ctrl.setValue -> shown', JSON.stringify(input.value), '| last call', cva.log.at(-1));
f.componentInstance.ctrl.disable(); await f.whenStable(); console.log('ctrl.disable() -> input.disabled', input.disabled, '| last call', cva.log.at(-1));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
setup calls: writeValue("MSCU1234567"), setDisabledState(false), registerOnChange, registerOnTouched
shown: "MSCU 1234567"
user typed "tcnu 98-7654 3" -> control value "TCNU9876543" shown "TCNU 9876543" valid true touched false
after blur touched: true
ctrl.setValue -> shown "ABCD 7654321" | last call writeValue("ABCD7654321")
ctrl.disable() -> input.disabled true | last call setDisabledState(true)
```

**Real call order on setup:** `writeValue` (the initial value), `setDisabledState(false)`, `registerOnChange`, `registerOnTouched`. Then:
- model -> view: `ctrl.setValue(...)` calls `writeValue`;
- view -> model: your component calls the registered `onChange(clean)`;
- blur -> `onTouched()` -> `touched=true`;
- `ctrl.disable()` -> `setDisabledState(true)`.

The component formats for display (`TCNU 9876543`) but stores the clean value (`TCNU9876543`), the same as a JSON serializer vs the display layer.

**Mistakes:**
- Calling `onChange` inside `writeValue`: this causes an infinite loop or marks the form dirty on load.
- Forgetting `multi: true`: `NG_VALUE_ACCESSOR` is a multi-provider token (R19).
- Using `forwardRef` is needed because the class is used before it's defined in its own decorator.

## 7. Form events: valueChanges, statusChanges and the unified `events` stream
```ts
import { FormControl, FormGroup, Validators, ValueChangeEvent, StatusChangeEvent, TouchedChangeEvent, PristineChangeEvent, FormResetEvent } from '@angular/forms';
import { debounceTime, distinctUntilChanged, filter, map } from 'rxjs';
const g = new FormGroup({ port: new FormControl('', { nonNullable: true, validators: Validators.required }), qty: new FormControl(1, { nonNullable: true }) });
const log: string[] = [];
g.valueChanges.subscribe((v) => log.push(`valueChanges ${JSON.stringify(v)}`));
g.statusChanges.subscribe((s) => log.push(`statusChanges ${s}`));
g.events.subscribe((e) => log.push(`  events: ${e.constructor.name}${e instanceof ValueChangeEvent ? ' ' + JSON.stringify(e.value) : e instanceof StatusChangeEvent ? ' ' + e.status : e instanceof TouchedChangeEvent ? ' touched=' + e.touched : e instanceof PristineChangeEvent ? ' pristine=' + e.pristine : ''} (source: ${e.source === g ? 'group' : 'child'})`));
log.push('--- port.setValue("INMAA")'); g.controls.port.setValue('INMAA');
log.push('--- qty.setValue(5, {emitEvent:false})'); g.controls.qty.setValue(5, { emitEvent: false });
log.push('--- port.markAsTouched(); markAsDirty()'); g.controls.port.markAsTouched(); g.controls.port.markAsDirty();
log.push('--- reset()'); g.reset();
console.log(log.join('\n'));
console.log('value now:', JSON.stringify(g.value), '(qty silently changed to 5 earlier, then reset to 1)');
// typical search box pipeline (virtual time not needed: real 30 ms timers)
const q = new FormControl('', { nonNullable: true }); const got: string[] = [];
q.valueChanges.pipe(map((s) => s.trim()), debounceTime(30), distinctUntilChanged(), filter((s) => s.length >= 2)).subscribe((s) => got.push(s));
for (const s of ['c', 'ch', 'che', 'chen ']) q.setValue(s);
await new Promise((r) => setTimeout(r, 50)); q.setValue('chen'); await new Promise((r) => setTimeout(r, 50)); q.setValue('m'); await new Promise((r) => setTimeout(r, 50));
console.log('search terms sent:', JSON.stringify(got));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
--- port.setValue("INMAA")
  events: ValueChangeEvent {"port":"INMAA","qty":1} (source: child)
  events: StatusChangeEvent VALID (source: child)
valueChanges {"port":"INMAA","qty":1}
statusChanges VALID
--- qty.setValue(5, {emitEvent:false})
--- port.markAsTouched(); markAsDirty()
  events: TouchedChangeEvent touched=true (source: child)
  events: PristineChangeEvent pristine=false (source: child)
--- reset()
  events: PristineChangeEvent pristine=true (source: group)
  events: TouchedChangeEvent touched=false (source: group)
  events: ValueChangeEvent {"port":"","qty":1} (source: group)
  events: StatusChangeEvent INVALID (source: group)
valueChanges {"port":"","qty":1}
statusChanges INVALID
  events: FormResetEvent (source: group)
value now: {"port":"","qty":1} (qty silently changed to 5 earlier, then reset to 1)
search terms sent: ["chen"]
```

**What the real run shows:**
- Each change produces `ValueChangeEvent` + `StatusChangeEvent` on the unified `events` stream (v18+), plus `TouchedChangeEvent`, `PristineChangeEvent` and `FormResetEvent` (there's also `FormSubmittedEvent`, from memory, not run on the box). `source` tells you which control started it; child events bubble to the group.
- `{ emitEvent: false }` changed `qty` **silently**: no events at all. Use it when you patch a form from the server, to avoid triggering your own save logic. Overusing it means your UI won't react.
- The search pipeline (`debounceTime` + `distinctUntilChanged` + a min length) sent **one** request (`chen`) for 6 edits: `'chen '` and `'chen'` are the same after `trim`, and `'m'` was too short.

## 8. Signal Forms (Angular 22, public API)
> **In one line:** `form(modelSignal, schema)` turns a plain signal object into a tree of fields; `[formField]` binds a field to an input; validation, disabled and hidden rules are declared in one schema function; everything is a signal.
>
> **Picture:** instead of a ledger *about* the stock (reactive forms copy values into controls), the shelf itself has labels and rules stuck on it.

The API was read from the installed `@angular/forms/signals` typings (`@publicApi 22.0`: stable in this version) and then run:

```ts
import { Component, signal } from '@angular/core';
import { form, FormField, required, min, max, validate, applyEach, disabled, submit, email } from '@angular/forms/signals';
interface Crew { name: string; rank: string }
interface Booking { bookingNo: string; email: string; containers: number; reefer: boolean; temperature: number; crew: Crew[] }
@Component({
  selector: 'booking-form', imports: [FormField],
  template: `
  <input [formField]="f.bookingNo" /> <input [formField]="f.email" /> <input type="number" [formField]="f.containers" />
  <input type="checkbox" [formField]="f.reefer" /> <input type="number" [formField]="f.temperature" />
  <p>{{ f().valid() ? 'VALID' : 'INVALID' }} | errors: @for (e of f().errorSummary(); track $index) {{{ e.kind }} }</p>`,
})
class BookingForm {
  model = signal<Booking>({ bookingNo: '', email: 'ops@solverminds', containers: 0, reefer: false, temperature: 0, crew: [{ name: 'Ravi', rank: 'MASTER' }, { name: '', rank: 'AB' }] });
  f = form(this.model, (p) => {
    required(p.bookingNo, { message: 'Booking number is required' });
    validate(p.bookingNo, ({ value }) => (value() && !/^BKG-\d+$/.test(value()) ? { kind: 'bookingFormat', message: 'Use BKG-123' } : undefined));
    email(p.email); min(p.containers, 1); max(p.containers, 50);
    disabled(p.temperature, ({ valueOf }) => !valueOf(p.reefer));          // temperature only editable for reefer cargo
    applyEach(p.crew, (c) => { required(c.name); });
  });
}
const fx = TestBed.createComponent(BookingForm); await fx.whenStable(); const c = fx.componentInstance; const el = fx.nativeElement as HTMLElement;
const ins = Array.from(el.querySelectorAll('input')) as HTMLInputElement[];
// domino (the server DOM used by these tests) has no input.valueAsNumber; a real browser does. Tiny polyfill for the test only:
for (const i of ins.filter((i) => i.type === 'number')) Object.defineProperty(i, 'valueAsNumber', { get() { return this.value === '' ? NaN : Number(this.value); }, set(v: number) { this.value = String(v); } });
const p = () => el.querySelector('p')!.textContent!.replace(/\s+/g, ' ').trim();
console.log('initial:', p()); console.log('  temperature input disabled:', ins[4].disabled, '| crew[1].name errors:', JSON.stringify(c.f.crew[1].name().errors().map((e) => e.kind)));
ins[0].value = 'BKG-77'; ins[0].dispatchEvent(new Event('input')); ins[2].value = '3'; ins[2].dispatchEvent(new Event('input'));
ins[1].value = 'ops@solverminds.com'; ins[1].dispatchEvent(new Event('input')); await fx.whenStable();
console.log('after typing:', p()); console.log('  model is the source of truth:', JSON.stringify({ ...c.model(), crew: undefined }), '| containers type:', typeof c.model().containers);
ins[3].checked = true; ins[3].dispatchEvent(new Event('input')); await fx.whenStable(); console.log('reefer ticked -> temperature disabled:', ins[4].disabled, '| model.reefer', c.model().reefer);
c.f.crew[1].name().value.set('Arun'); await fx.whenStable(); console.log('crew[1] named:', p());
let actionRuns = 0;
const save = { action: async () => { actionRuns++; return [{ fieldTree: c.f.bookingNo, kind: 'server', message: 'BKG-77 already exists' }]; } };
c.f.containers().value.set(0); console.log('submit while INVALID ->', await submit(c.f, save), '| action ran', actionRuns, 'times | bookingNo touched', c.f.bookingNo().touched());
c.f.containers().value.set(3);
const ok = await submit(c.f, save);
await fx.whenStable(); console.log('submit returned', ok, '| action ran', actionRuns, '| bookingNo errors:', JSON.stringify(c.f.bookingNo().errors().map((e) => `${e.kind}: ${e.message}`)), '|', p());
c.f.bookingNo().value.set('BKG-78'); await fx.whenStable(); console.log('user edits bookingNo -> errors:', JSON.stringify(c.f.bookingNo().errors().map((e) => e.kind)), '|', p());
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
initial: INVALID | errors: required min required
  temperature input disabled: true | crew[1].name errors: ["required"]
after typing: INVALID | errors: required
  model is the source of truth: {"bookingNo":"BKG-77","email":"ops@solverminds.com","containers":3,"reefer":false,"temperature":0} | containers type: number
reefer ticked -> temperature disabled: false | model.reefer true
crew[1] named: VALID | errors:
submit while INVALID -> false | action ran 0 times | bookingNo touched true
submit returned false | action ran 1 | bookingNo errors: ["server: BKG-77 already exists"] | INVALID | errors: server
user edits bookingNo -> errors: [] | VALID | errors:
```

**Dry run:**
1. Initial errors: `required` (bookingNo), `min` (containers 0), `required` (crew[1].name). The `email` rule accepted `ops@solverminds`, because Angular's email check (also `Validators.email`) doesn't require a dot in the domain. Add a `pattern` if you need one.
2. Typing went straight into **the model signal** (`c.model()` shows `BKG-77`, containers `3` as a **number**, parsed from a number input). There is no separate form value copy to keep in sync.
3. `disabled(p.temperature, ...)` is reactive: ticking `reefer` (a real `input` event on the checkbox) enabled the temperature field.
4. `applyEach(p.crew, ...)` applied rules to every array row; naming crew[1] made the form valid.
5. `submit()`: while invalid, it marks everything touched and **doesn't run the action** (real: 0 runs, returns `false`). When valid, the action ran; its returned server error was attached to the `bookingNo` field (`server: BKG-77 already exists`). **Editing the field cleared the server error** automatically.

**Fixes made after the first run (disclosed):**
- The number input didn't update the model in the test. The real cause is that domino lacks `valueAsNumber`, which Signal Forms reads (seen in the installed `signals.mjs`). I added the 2-line polyfill for the test.
- My checkbox test dispatched `change`; Signal Forms listens to `input` (browsers fire both for checkboxes). The test now sends `input`.
- My first `submit` call ran on an invalid form and silently did nothing, which is how I found point 5.

**Should Vicky use Signal Forms at work?** Reactive forms are what most existing enterprise Angular code (and most interview questions) use. Learn reactive forms deeply; know Signal Forms as "the new way" and be able to show the snippet above. Interop exists (`@angular/forms/signals/compat` is in the package), but I didn't run it.

## 9. Common mistakes
1. Sending `form.value` when some controls are disabled: the fields are missing. Use `getRawValue()`.
2. Non-`nonNullable` controls: `reset()` gives `null`, and the types say `string | null` everywhere.
3. `setValue` with a partial object -> NG01002. Use `patchValue`.
4. Showing errors before the user touched the field. Gate on `touched` (or on a "submitted" flag).
5. An async validator without a delay -> one request per keystroke. An async validator that never completes -> PENDING forever.
6. Putting cross-field errors on a control: they belong on the group.
7. `@for ... track $index` on a `FormArray` with removals.
8. Subscribing to `valueChanges` without cleanup in a component that outlives the form (R21). Use `takeUntilDestroyed`.
9. A CVA calling `onChange` in `writeValue`.
10. Trusting client validation: Spring must validate again (`@Valid` + Bean Validation, returning a 400 with field errors that you map back onto controls with `setErrors`, or with a Signal Forms `submit` result).

## 10. Interview questions
1. **Template-driven vs reactive?** Template-driven: the model lives in the template, async, less code, harder to test and to make dynamic. Reactive: explicit tree in TS, synchronous access, typed, easy unit tests, `FormArray`, easy to compose validators. Enterprise default: reactive.
2. **What is `ControlValueAccessor`?** The bridge between a form control and a UI element (4 methods + the `NG_VALUE_ACCESSOR` multi-provider). Built-in ones exist for input, checkbox, select, radio and number.
3. **`setValue` vs `patchValue`?** All keys are required vs a partial object is fine (the real NG01002 above).
4. **`value` vs `getRawValue()`?** `value` excludes disabled controls.
5. **How do you write an async validator that doesn't spam the server?** Return `timer(300).pipe(switchMap(() => api.check(v)), map(...), first())`. Angular unsubscribes the previous one on each change. Plus, sync validators run first.
6. **Where do cross-field validators go?** On the parent `FormGroup` (`{ validators: [...] }`); read with `group.hasError('key')`.
7. **Typed forms?** Since v14 controls are generic (`FormControl<string>`); `nonNullable` removes `null`; `FormRecord` is for dynamic keys; `UntypedFormGroup` is the escape hatch for migration.
8. **`updateOn`?** `'change'` (default), `'blur'` or `'submit'`: when the value and validators update.
9. **What are Signal Forms?** The v22 API: `form(signal(model), schema)`, `[formField]`, schema rules (`required`, `validate`, `validateAsync`/`validateHttp`, `disabled`, `hidden`, `applyEach`), `submit()` with server errors mapped to fields. The model signal is the single source of truth.
10. **How do you show server-side validation errors from Spring?** Return 400 with `{field: message}`; in Angular, `form.get(field)?.setErrors({ server: message })`, or return them from a Signal Forms `submit` action (shown above).

## 11. Scenario questions
1. **"Booking form: country is disabled for existing bookings, and after save the backend says country is null."** -> `form.value` drops disabled controls; send `getRawValue()`, or make the field read-only instead of disabled.
2. **"The username availability check makes 15 requests while typing."** -> Add `timer(300)` before the call inside the async validator (the previous one is cancelled), or `updateOn: 'blur'`.
3. **"A date-range picker component must work inside our reactive forms."** -> Implement `ControlValueAccessor` (value `{from, to}`), provide `NG_VALUE_ACCESSOR` with `multi: true`, call `onTouched` on blur, and support `setDisabledState`.
4. **"Crew list: removing row 2 makes row 3 show row 2's text."** -> `track $index`; use `track control`.
5. **"Patching the form from the server triggers the auto-save."** -> `patchValue(data, { emitEvent: false })`, or filter auto-save to user-dirty changes.
6. **"The Spring API returns `{ errors: { bookingNo: 'duplicate' } }`."** -> Map each to `form.controls[key].setErrors({ server: msg })` and display it with the field's other errors; the error clears on the next edit, because the validators re-run and replace it.

## 12. Revision summary
- Three APIs: template-driven (`ngModel`), reactive (`FormGroup`, the enterprise default), Signal Forms (`form()` + `[formField]`, public in v22).
- A control = value + validators -> errors -> status (`VALID/INVALID/PENDING/DISABLED`) + touched/dirty. Cross-checked with a mini model on 12,000 random ops.
- `nonNullable` -> reset to initial and no `| null`. `patchValue` for partials. `getRawValue()` includes disabled fields.
- Validators: pure functions; sync -> async order; async ones are cancelled on change (add a delay); cross-field on the group.
- `FormArray` for dynamic rows; `track` the control.
- CVA: 4 methods + `NG_VALUE_ACCESSOR` (multi). Never call `onChange` from `writeValue`.
- `events` stream (Value/Status/Touched/Pristine/Reset); `emitEvent: false` for silent updates.
- Signal Forms: the model signal is the truth; schema rules; `submit()` won't run when invalid and maps server errors to fields.
- Always validate again on the Spring side.

Practice: [day-R23-practice.md](day-R23-practice.md).
