# Fullstack Roadmap Day R17: Angular Components in Depth (Directives, Pipes, Lifecycle, Encapsulation, Projection, Dynamic Components, Signal Inputs/Outputs)

**Goal:** know every building block a component is made of and how components talk to each other, well enough to explain the internals in an interview and to write your own directives and pipes.

**Plan position:** Month 4, Angular day 2. Builds on R16 (bindings, standalone, what `@Component` compiles to).

**How this note was verified:** same setup as R16. Every "Real output" block was compiled with the real Angular AOT compiler `ngc` 22.3.2 (TypeScript 6.0.3, `strictTemplates`) and run in node v24.22.1 with `TestBed` on the server testing platform. The hidden harness lines are the four `TestBed` setup lines shown in R16, plus a `clean()` helper that removes Angular's `_ngcontent-*` attributes and `<!--comment-->` anchors from printed HTML so it's readable (section 5 prints them raw on purpose). Anything not run says **from memory, not run on the box**.

---

## 1. Directives: components without a template
> **In one line:** a directive is a class that attaches behaviour to an element you already have; a component is just a directive **with** its own template.
>
> **Picture:** a component is a new appliance; a directive is an attachment you clip onto an existing one (a filter on a tap).

**New terms:**
- **Attribute directive**: changes the look or behaviour of its host element (`appHighlight`, `ngClass`, `ngStyle`, `ngModel`).
- **Structural directive**: adds or removes DOM by stamping a template (`*ngIf`, `*ngFor`, your own `*appUnless`). The `*` is sugar.
- **Host element**: the element the directive sits on.
- **`host: {...}`**: metadata that binds host properties/events from the directive (replaces the older `@HostBinding`/`@HostListener` decorators, which still work).
- **`TemplateRef`**: a handle to an `<ng-template>` block: a "stamp" that hasn't been printed yet.
- **`ViewContainerRef`**: a place in the DOM where you can insert views (prints of the stamp) or components.
- **Embedded view**: one print of a `TemplateRef`.

```ts
import { Component, Directive, ElementRef, TemplateRef, ViewContainerRef, effect, inject, input, signal } from '@angular/core';
import { NgClass, NgStyle } from '@angular/common';

// 1) Attribute directive: changes the LOOK/behaviour of an existing element
@Directive({
  selector: '[appHighlight]',
  host: { '(mouseenter)': 'on.set(true)', '(mouseleave)': 'on.set(false)', '[style.backgroundColor]': 'on() ? color() : null' },
})
class Highlight { color = input('yellow', { alias: 'appHighlight' }); on = signal(false); }

// 2) Structural directive: adds/removes DOM by stamping a <ng-template>
@Directive({ selector: '[appUnless]' })
class Unless {
  private tpl = inject(TemplateRef); private vcr = inject(ViewContainerRef);
  appUnless = input.required<boolean>();
  private shown = false;
  constructor() {
    effect(() => {
      const cond = this.appUnless();
      if (!cond && !this.shown) { this.vcr.createEmbeddedView(this.tpl); this.shown = true; }
      else if (cond && this.shown) { this.vcr.clear(); this.shown = false; }
    });
  }
}
// 3) Structural directive with a context: *appRepeat="3; let i = index"
@Directive({ selector: '[appRepeat]' })
class Repeat {
  private tpl = inject<TemplateRef<{ $implicit: number; index: number }>>(TemplateRef); private vcr = inject(ViewContainerRef);
  appRepeat = input.required<number>();
  constructor() { effect(() => { this.vcr.clear(); for (let i = 0; i < this.appRepeat(); i++) this.vcr.createEmbeddedView(this.tpl, { $implicit: i, index: i }); }); }
}
// 4) Direct DOM access through ElementRef (use sparingly)
@Directive({ selector: '[appAutoTitle]' })
class AutoTitle { constructor() { const el = inject(ElementRef).nativeElement as HTMLElement; el.title = el.textContent!.trim(); } }   // BUG on purpose: text not created yet
@Directive({ selector: '[appAutoTitleFixed]' })
class AutoTitleFixed { private el = inject(ElementRef).nativeElement as HTMLElement; ngOnInit() { this.el.title = this.el.textContent!.trim(); } }

@Component({
  selector: 'app-dirs', imports: [Highlight, Unless, Repeat, AutoTitle, AutoTitleFixed, NgClass, NgStyle],
  template: `
    <p class="h" appHighlight="lightblue">hover me</p>
    <p *appUnless="loggedIn()">Please log in</p>
    <ng-template [appUnless]="loggedIn()"><p>(desugared form) Please log in</p></ng-template>
    <span *appRepeat="3; let i = index">[{{ i }}]</span>
    <b appAutoTitle>MAERSK ESSEX</b> <b appAutoTitleFixed>EVER GIVEN</b>
    <i [ngClass]="{ late: late, ok: !late }" [ngStyle]="{ 'font-size.px': 12 }">eta</i>`,
})
class Dirs { loggedIn = signal(false); late = true; }

const f = TestBed.createComponent(Dirs); await f.whenStable();
const r = f.nativeElement as HTMLElement;
console.log(clean(r.innerHTML).replace(/\s+</g, '<'));
const h = r.querySelector('.h') as HTMLElement;
h.dispatchEvent(new Event('mouseenter')); await f.whenStable(); console.log('after mouseenter:', h.getAttribute('style'));
h.dispatchEvent(new Event('mouseleave')); await f.whenStable(); console.log('after mouseleave:', JSON.stringify(h.getAttribute('style')));
f.componentInstance.loggedIn.set(true); await f.whenStable();
console.log('after login, "log in" texts left:', (r.textContent!.match(/log in/g) ?? []).length);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
<p apphighlight="lightblue" class="h">hover me</p><p>Please log in</p><p>(desugared form) Please log in</p><span>[0]</span><span>[1]</span><span>[2]</span><b appautotitle="" title="">MAERSK ESSEX</b><b appautotitlefixed="" title="EVER GIVEN">EVER GIVEN</b><i class="late" style="font-size: 12px;">eta</i>
after mouseenter: background-color: lightblue;
after mouseleave: ""
after login, "log in" texts left: 0
```

**Dry run:**
1. `appHighlight="lightblue"` sets the directive's `color` input through the alias. On `mouseenter`, the host listener sets `on` to `true`; the host style binding writes `background-color: lightblue`. On `mouseleave` it's set to `null`, so Angular **removes** the style (empty string).
2. `*appUnless="loggedIn()"` is rewritten by the compiler to `<ng-template [appUnless]="loggedIn()"><p>...</p></ng-template>`. The second paragraph proves this: written by hand, it behaves identically.
3. In `Unless`, the `effect` (R18) reads `appUnless()`. It's `false`, so it calls `createEmbeddedView(tpl)` once. After `loggedIn.set(true)`, the effect re-runs and `vcr.clear()` removes it. The final count of "log in" texts is `0`.
4. `*appRepeat="3; let i = index"` passes a **context object** `{ $implicit, index }` to each print. `let i = index` reads `context.index`; `let x` alone would read `$implicit`.
5. **Gotcha found in the real run:** `AutoTitle` reads `textContent` in its **constructor** and gets `""` (`title=""`), because Angular creates the directive while creating the `<b>` element, **before** the text node inside it exists. `AutoTitleFixed` does it in `ngOnInit` and gets `EVER GIVEN`.

**Built-in directives you'll meet in existing code:** `NgClass`, `NgStyle` (shown), `NgTemplateOutlet`, `NgComponentOutlet` (section 7), `NgModel`. The old structural ones, `*ngIf`, `*ngFor` and `*ngSwitch`, are replaced by the built-in control flow `@if`/`@for`/`@switch` (R18). **From memory, not run on the box:** they are deprecated in recent versions and `ng generate @angular/core:control-flow` migrates them.

**Java/Spring tie-in:** an attribute directive is like a servlet `Filter` or an AOP aspect for one element: it adds behaviour without the element knowing.

**Cost:** each directive instance is one object plus its bindings, checked like a component's. Structural directives cost a view creation per stamp (O(nodes in the template)).

## 2. Pipes: formatting in the template
> **In one line:** a pipe is a function you apply in a template with `|` to turn a value into display text (`{{ eta | date:'dd-MMM' }}`).
>
> **Picture:** a juice machine: fruit in, juice out. A **pure** pipe remembers the last fruit and reuses the juice if you give it the same fruit again.

**New terms:**
- **Pure pipe** (default): Angular re-runs `transform` only when an input changes (`===` for objects, so a mutated array does **not** count).
- **Impure pipe** (`pure: false`): re-runs on **every** change-detection pass (`async`, `json` and `keyvalue` are impure).
- **Locale**: number/date formatting rules for a region (`en-IN` puts commas as 12,34,567). Registered with `registerLocaleData` and selected with the `LOCALE_ID` token.

```ts
import { Component, Pipe, PipeTransform, signal, LOCALE_ID } from '@angular/core';
import { CurrencyPipe, DatePipe, DecimalPipe, PercentPipe, UpperCasePipe, JsonPipe, SlicePipe, KeyValuePipe, registerLocaleData } from '@angular/common';
import localeEnIn from '@angular/common/locales/en-IN';
registerLocaleData(localeEnIn);

let pureCalls = 0, impureCalls = 0, methodCalls = 0;
@Pipe({ name: 'teu' })                        // pure by default: re-runs only when the INPUT reference/value changes
class TeuPipe implements PipeTransform { transform(n: number, unit = 'TEU') { pureCalls++; return `${n} ${unit}`; } }
@Pipe({ name: 'teuImpure', pure: false })     // impure: re-runs on EVERY change detection pass
class TeuImpurePipe implements PipeTransform { transform(n: number) { impureCalls++; return `${n} TEU`; } }

@Component({
  selector: 'app-pipes',
  imports: [CurrencyPipe, DatePipe, DecimalPipe, PercentPipe, UpperCasePipe, JsonPipe, SlicePipe, KeyValuePipe, TeuPipe, TeuImpurePipe],
  template: `
<pre>
date      : {{ eta | date: 'dd-MMM-yyyy HH:mm' : '+0530' }}
currencyIN: {{ 1234567.5 | currency: 'INR' }}
currencyUS: {{ 1234567.5 | currency: 'USD' : 'symbol' : '1.0-0' : 'en-US' }}
decimal   : {{ 3.14159 | number: '1.2-2' }}
percent   : {{ 0.256 | percent }}
upper     : {{ 'inmaa' | uppercase }}
slice     : {{ [1, 2, 3, 4, 5] | slice: 1 : 3 }}
json      : {{ { imo: 9321483 } | json }}
keyvalue  : @for (kv of ports | keyvalue; track kv.key) {{{ kv.key }}={{ kv.value }} }
custom    : {{ teu() | teu }} / {{ teu() | teu: 'containers' }} / {{ teu() | teuImpure }} / {{ viaMethod(teu()) }}
other     : {{ other() }}
</pre>`,
  providers: [{ provide: LOCALE_ID, useValue: 'en-IN' }],
})
class Pipes {
  eta = new Date(Date.UTC(2026, 11, 9, 6, 0)); ports = { SGSIN: 'Singapore', INMAA: 'Chennai' };
  teu = signal(2); other = signal(0);
  viaMethod(n: number) { methodCalls++; return `${n} TEU`; }
}
const f = TestBed.createComponent(Pipes); await f.whenStable();
console.log((f.nativeElement as HTMLElement).querySelector('pre')!.textContent!.trim());
const before = { pureCalls, impureCalls, methodCalls };
for (let i = 1; i <= 5; i++) { f.componentInstance.other.set(i); await f.whenStable(); }   // 5 re-renders, teu unchanged
console.log('after 5 unrelated updates:', { pure: pureCalls - before.pureCalls, impure: impureCalls - before.impureCalls, method: methodCalls - before.methodCalls });
f.componentInstance.teu.set(3); await f.whenStable();
console.log('after teu changed        :', { pure: pureCalls - before.pureCalls, impure: impureCalls - before.impureCalls, method: methodCalls - before.methodCalls });
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
date      : 09-Dec-2026 11:30
currencyIN: ₹12,34,567.50
currencyUS: $1,234,568
decimal   : 3.14
percent   : 26%
upper     : INMAA
slice     : 2,3
json      : {
  "imo": 9321483
}
keyvalue  : INMAA=Chennai SGSIN=Singapore 
custom    : 2 TEU / 2 containers / 2 TEU / 2 TEU
other     : 0
after 5 unrelated updates: { pure: 0, impure: 5, method: 5 }
after teu changed        : { pure: 2, impure: 6, method: 6 }
```

**Reading the output:**
- `date` with timezone `+0530`: 06:00 UTC printed as `11:30`. Always pass the zone, or the user's browser zone is used.
- `currency: 'INR'` under `en-IN` gives Indian grouping `₹12,34,567.50`; the `en-US` locale with digits `1.0-0` gives `$1,234,568` (rounded).
- `keyvalue` sorts keys by default (INMAA before SGSIN, though the object had SGSIN first).
- **The key measurement:** after 5 unrelated updates, the pure pipe ran **0** times, while the impure pipe and the template method ran **5** times each. When `teu` changed, the pure pipe ran **2** times (it's used twice in the template with different arguments, and each usage has its own instance).

**Simple equivalent of a pure pipe (what Angular does for you):**

```ts
// from memory, not run on the box: the caching idea behind pure pipes
class PurePipeSlot { lastArgs?: unknown[]; lastResult: unknown;
  call(pipe: PipeTransform, ...args: unknown[]) {
    if (!this.lastArgs || args.some((a, i) => !Object.is(a, this.lastArgs![i]))) {
      this.lastArgs = args; this.lastResult = pipe.transform(...args);
    }
    return this.lastResult;
  } }
```

Cost: a pure pipe is O(arguments) comparisons per check plus `transform` only on change. A method call in a template is the full method cost on every check.

**Java tie-in:** like a `Formatter`/`Converter` in Spring MVC, with a one-entry cache.

## 3. Lifecycle hooks
> **In one line:** hooks are methods Angular calls at fixed moments: after inputs are set, after children are ready, on every check, and before destroy.
>
> **Picture:** moving into a flat: sign the lease (constructor), receive the keys and the address (inputs -> `ngOnChanges`), move in (`ngOnInit`), furniture delivered (`ngAfterContentInit`), rooms painted (`ngAfterViewInit`), move out (`ngOnDestroy`).

```ts
import { Component, input, signal, OnChanges, OnInit, DoCheck, AfterContentInit, AfterContentChecked, AfterViewInit, AfterViewChecked, OnDestroy, SimpleChanges, DestroyRef, inject } from '@angular/core';
const log: string[] = [];
@Component({ selector: 'child-c', template: `<i>{{ name() }}</i>` })
class Child implements OnChanges, OnInit, DoCheck, AfterContentInit, AfterContentChecked, AfterViewInit, AfterViewChecked, OnDestroy {
  name = input('');
  constructor() { log.push(`child constructor (input name = "${this.name()}")`); inject(DestroyRef).onDestroy(() => log.push('child DestroyRef.onDestroy callback')); }
  ngOnChanges(c: SimpleChanges) { log.push(`child ngOnChanges ${JSON.stringify(Object.fromEntries(Object.entries(c).map(([k, v]) => [k, [v.previousValue, v.currentValue, v.firstChange]])))}`); }
  ngOnInit() { log.push(`child ngOnInit (input name = "${this.name()}")`); }
  ngDoCheck() { log.push('child ngDoCheck'); }
  ngAfterContentInit() { log.push('child ngAfterContentInit'); }
  ngAfterContentChecked() { log.push('child ngAfterContentChecked'); }
  ngAfterViewInit() { log.push('child ngAfterViewInit'); }
  ngAfterViewChecked() { log.push('child ngAfterViewChecked'); }
  ngOnDestroy() { log.push('child ngOnDestroy'); }
}
@Component({ selector: 'parent-c', imports: [Child], template: `@if (show()) { <child-c [name]="name()" /> }` })
class Parent implements OnInit, AfterViewInit {
  show = signal(true); name = signal('ESSEX');
  constructor() { log.push('parent constructor'); }
  ngOnInit() { log.push('parent ngOnInit'); }
  ngAfterViewInit() { log.push('parent ngAfterViewInit (children are ready now)'); }
}
const f = TestBed.createComponent(Parent);
log.push('--- first whenStable'); await f.whenStable();
log.push('--- change input'); f.componentInstance.name.set('EVER GIVEN'); await f.whenStable();
log.push('--- hide child'); f.componentInstance.show.set(false); await f.whenStable();
console.log(log.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
parent constructor
--- first whenStable
parent ngOnInit
child constructor (input name = "")
child ngOnChanges {"name":[null,"ESSEX",true]}
child ngOnInit (input name = "ESSEX")
child ngDoCheck
child ngAfterContentInit
child ngAfterContentChecked
child ngAfterViewInit
child ngAfterViewChecked
parent ngAfterViewInit (children are ready now)
--- change input
child ngOnChanges {"name":["ESSEX","EVER GIVEN",false]}
child ngDoCheck
child ngAfterContentChecked
child ngAfterViewChecked
--- hide child
child ngOnDestroy
child DestroyRef.onDestroy callback
```

| Hook | When (as seen above) | Use it for | Spring cousin |
|---|---|---|---|
| `constructor` | Object created, **inputs not set yet** (`name = ""`) | `inject()` services only | bean constructor |
| `ngOnChanges(changes)` | Before `ngOnInit` and whenever an input binding changes; gives previous/current/firstChange | React to input changes (with signal inputs, prefer `computed`/`effect`) | |
| `ngOnInit` | Once, after the first `ngOnChanges`; inputs are set (`ESSEX`) | Start loading data | `@PostConstruct` |
| `ngDoCheck` | Every check of this component | Custom change detection (rare, expensive) | |
| `ngAfterContentInit` / `Checked` | After projected content (`<ng-content>`) is ready / checked | Read `contentChild` | |
| `ngAfterViewInit` / `Checked` | After the component's own view and children are ready / checked | Read `viewChild`, measure DOM | |
| `ngOnDestroy` / `DestroyRef.onDestroy` | Before removal (the `@if` became false) | Unsubscribe, clear timers | `@PreDestroy` |

**Dry run of the order:** here the child sits inside `@if`, and the parent's `ngOnInit` runs **before** the child is even constructed, because `@if` creates its content during the parent's *update* pass. A child written directly in the template (no `@if`) is constructed during the parent's *create* pass, so all constructors come first. Practice P3 shows this for App > Mid > Leaf: `App.ctor -> Mid.ctor -> Leaf.ctor -> App.init -> Mid.init -> Leaf.init`. **Correction disclosed:** the first draft of this paragraph said "the parent's ngOnInit always runs before the child is constructed"; P3's real run showed that's only true for children inside `@if`/`@for`, so the text was fixed. In both cases the parent's `ngAfterViewInit` runs **after** all the child's hooks. On an input change, only `ngOnChanges`, `ngDoCheck` and the `...Checked` hooks run again. On hide, `ngOnDestroy` runs, then `DestroyRef` callbacks (`DestroyRef` is the modern injectable alternative, handy in services and functions).

**Rendering hooks:** `afterNextRender` / `afterEveryRender` run after the browser DOM is updated. They are meant for DOM measurement and third-party charts. **From memory, not run on the box:** they don't run during server-side rendering, so they're the safe place for browser-only code.

## 4. View encapsulation: whose CSS is it?
> **In one line:** by default a component's CSS only affects that component's own template, because Angular rewrites the selectors and tags the elements with unique attributes.
>
> **Picture:** every flat in a building gets its own colour of paint with the flat number written on the tin, so painters can't paint the wrong flat.

This run prints the raw HTML and the real `<style>` text that Angular put into the document:

```ts
import { Component, ViewEncapsulation } from '@angular/core';
import { DOCUMENT } from '@angular/common';
@Component({ selector: 'card-emu', template: `<p class="t">emulated</p>`, styles: `.t { color: red } :host { display: block }` })
class CardEmulated {}
@Component({ selector: 'card-none', template: `<p class="t2">none</p>`, styles: `.t2 { color: blue }`, encapsulation: ViewEncapsulation.None })
class CardNone {}
@Component({ selector: 'app-enc', imports: [CardEmulated, CardNone], template: `<card-emu /><card-none /><p class="t">outside</p>` })
class Enc {}
const f = TestBed.createComponent(Enc); await f.whenStable();
console.log('HTML:\n' + (f.nativeElement as HTMLElement).innerHTML.replace(/></g, '>\n<'));
const styles = Array.from(TestBed.inject(DOCUMENT).querySelectorAll('style')).map(s => s.textContent!.trim()).filter(Boolean);
console.log('STYLES Angular added to <head>:\n' + styles.join('\n'));
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
HTML:
<card-emu _nghost-a-c2086129013="">
<p _ngcontent-a-c2086129013="" class="t">emulated</p>
</card-emu>
<card-none>
<p class="t2">none</p>
</card-none>
<p class="t">outside</p>
STYLES Angular added to <head>:
.t[_ngcontent-a-c2086129013] { color: red } [_nghost-a-c2086129013] { display: block }
.t2 { color: blue }
```

**What happened:**
- **Emulated** (default): `.t` became `.t[_ngcontent-a-c2086129013]`, and only elements inside `card-emu` carry that attribute. The outer `<p class="t">outside</p>` has no attribute, so it is **not** red. `:host` became `[_nghost-...]` (styles the component's own tag).
- **None**: `.t2` stays global. It would colour **every** `.t2` on the page. Use it only for deliberate global styles.
- **ShadowDom**: uses the browser's real Shadow DOM (true isolation, styles don't leak in or out). **From memory, not run on the box:** the Node DOM emulation used here doesn't support it.
- To style a child component from a parent, use the child's inputs/CSS variables, or the deprecated `::ng-deep` (from memory, not run on the box: still works, but avoid it).

Cost: compile-time selector rewriting; zero runtime cost beyond one attribute per element.

## 5. Content projection, template references and queries
> **In one line:** `<ng-content>` is a hole in a component's template where the **parent's** HTML is placed; queries (`viewChild`, `contentChild`) give the class a handle to elements or directives.
>
> **Picture:** a photo frame (the component) with slots: the frame decides where the photo goes, the buyer (the parent) supplies the photo.

**New terms:**
- **Content projection**: passing markup into a component between its tags (like `children` in React, or Thymeleaf fragments/layouts).
- **`select="[card-title]"`**: a multi-slot projection that picks elements matching a CSS selector; unmatched content goes into the default `<ng-content />`.
- **Fallback content**: what's inside `<ng-content>` shows when nothing matches (Angular 18+).
- **Template reference variable** `#box`: a name for an element (or directive) usable elsewhere in the template.
- **`viewChild` / `viewChildren`**: signal queries for things in the component's **own** template.
- **`contentChild` / `contentChildren`**: signal queries for things **projected in** by the parent.

```ts
import { Component, contentChild, contentChildren, viewChild, ElementRef, signal, Directive, input } from '@angular/core';

@Directive({ selector: '[appTab]' })
class TabMarker { title = input.required<string>({ alias: 'appTab' }); }

// A card with 3 slots: header, default body, footer (with fallback content)
@Component({
  selector: 'ui-card',
  template: `
    <div class="head"><ng-content select="[card-title]" /></div>
    <div class="body"><ng-content /></div>
    <div class="foot"><ng-content select="footer">default footer</ng-content></div>
    <small>tabs={{ tabTitles() }} firstTitle={{ firstTitle()?.nativeElement?.textContent }}</small>`,
})
class UiCard {
  tabs = contentChildren(TabMarker);                                  // projected children of a type
  firstTitle = contentChild('ttl', { read: ElementRef });            // projected element with #ttl
  tabTitles = () => this.tabs().map(t => t.title()).join(',');
}
@Component({
  selector: 'app-proj', imports: [UiCard, TabMarker],
  template: `
    <ui-card>
      <h3 card-title #ttl>Vessel ESSEX</h3>
      <p>body text</p>
      <span appTab="Cargo"></span><span appTab="Crew"></span>
    </ui-card>
    <ui-card><h3 card-title>Second</h3><footer>custom footer</footer></ui-card>
    <input #box value="typed" /><b>{{ box.value }}</b>`,
})
class Proj { box = viewChild.required<ElementRef<HTMLInputElement>>('box'); }

const f = TestBed.createComponent(Proj); await f.whenStable(); await f.whenStable();
const r = f.nativeElement as HTMLElement;
r.querySelectorAll('ui-card').forEach((c, i) => console.log(`card ${i}:`, clean(c.innerHTML).replace(/\s*\n\s*/g, '')));
console.log('viewChild box value from the class:', f.componentInstance.box().nativeElement.value, '| template ref read in template:', r.querySelector('b')!.textContent);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
card 0: <div class="head"><h3 card-title="">Vessel ESSEX</h3></div><div class="body"><p>body text</p><span apptab="Cargo"></span><span apptab="Crew"></span></div><div class="foot">default footer</div><small>tabs=Cargo,Crew firstTitle=Vessel ESSEX</small>
card 1: <div class="head"><h3 card-title="">Second</h3></div><div class="body"></div><div class="foot"><footer>custom footer</footer></div><small>tabs= firstTitle=</small>
viewChild box value from the class: typed | template ref read in template: typed
```

**Dry run:**
1. Card 0: `<h3 card-title>` matches the first slot; `<p>` and the two `appTab` spans go to the default slot; nothing matches `footer`, so `default footer` shows. `contentChildren(TabMarker)` found both tabs (`Cargo,Crew`), and `contentChild('ttl')` found the `#ttl` heading.
2. Card 1: a `<footer>` is supplied, so it replaces the fallback; no tabs.
3. `#box` is read both in the template (`{{ box.value }}`) and in the class through `viewChild.required(...)`.

**Gotcha:** projected content is created by the **parent**, even if the child never shows it (for example inside an `@if` in the child). If you need lazy content, the parent should pass an `<ng-template>` and the child stamps it with `ngTemplateOutlet`. From memory, not run on the box.

## 6. Dynamic components
> **In one line:** create components from code at runtime (alerts, dialogs, dashboard widgets) with `ViewContainerRef.createComponent()` or the `NgComponentOutlet` directive.
>
> **Picture:** a vending machine: the type of snack is chosen at runtime, not printed in the menu (template).

```ts
import { Component, ViewContainerRef, inject, input, output, viewChild, ComponentRef, Type } from '@angular/core';
import { NgComponentOutlet } from '@angular/common';

@Component({ selector: 'alert-ok', template: `<p class="ok">OK: {{ msg() }}</p>` })
class OkAlert { msg = input(''); }
@Component({ selector: 'alert-err', template: `<p class="err">ERROR: {{ msg() }} <button (click)="closed.emit()">x</button></p>` })
class ErrAlert { msg = input(''); closed = output<void>(); }

@Component({
  selector: 'app-dyn', imports: [NgComponentOutlet],
  template: `<div #host></div><hr/><ng-container *ngComponentOutlet="outletType; inputs: { msg: 'via outlet' }" />`,
})
class Dyn {
  host = viewChild.required('host', { read: ViewContainerRef });
  outletType: Type<unknown> = OkAlert;
  refs: ComponentRef<unknown>[] = [];
  show(kind: 'ok' | 'err', msg: string) {
    const ref = this.host().createComponent<OkAlert | ErrAlert>(kind === 'ok' ? OkAlert : ErrAlert);
    ref.setInput('msg', msg);                                     // the supported way to set inputs
    if (ref.instance instanceof ErrAlert) ref.instance.closed.subscribe(() => ref.destroy());
    this.refs.push(ref);
  }
}
const f = TestBed.createComponent(Dyn); await f.whenStable();
const r = f.nativeElement as HTMLElement;
f.componentInstance.show('ok', 'saved'); f.componentInstance.show('err', 'EDI upload failed'); await f.whenStable();
console.log(clean(r.innerHTML));
(r.querySelector('.err button') as HTMLButtonElement).click(); await f.whenStable();
console.log('after x:', clean(r.innerHTML));
console.log('host container length:', f.componentInstance.host().length);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
<div></div><alert-ok><p class="ok">OK: saved</p></alert-ok><alert-err><p class="err">ERROR: EDI upload failed <button>x</button></p></alert-err><hr><alert-ok><p class="ok">OK: via outlet</p></alert-ok>
after x: <div></div><alert-ok><p class="ok">OK: saved</p></alert-ok><hr><alert-ok><p class="ok">OK: via outlet</p></alert-ok>
host container length: 1
```

**Dry run:** `viewChild('host', { read: ViewContainerRef })` gives an insertion point **after** `<div #host>` (that's why the alerts appear as siblings, not inside the div). `createComponent(OkAlert)` and `(ErrAlert)` insert two components; `setInput('msg', ...)` sets their inputs, which works for signal and decorator inputs alike and marks them for checking. Clicking `x` emits `closed`, and `ref.destroy()` removes it. The container length drops from 2 to 1. `*ngComponentOutlet` does the same declaratively from a `Type` stored in a field.

**Internals:** `createComponent` looks up the component's `ɵcmp` (R16), creates its view and an element injector, and inserts the host element at the container's anchor comment. Cost: O(nodes in the component's template).

**Java tie-in:** like `applicationContext.getBean(type)` with a type picked at runtime; the container still wires its dependencies.

## 7. Component communication: inputs and outputs, old and new
> **In one line:** parents pass data **down** with inputs and children send events **up** with outputs; signal inputs (`input()`) and `output()` are the modern versions of `@Input` and `@Output`.

```ts
import { Component, Input, Output, EventEmitter, input, output, booleanAttribute, numberAttribute, computed, signal } from '@angular/core';

// Old style (decorators) -- still everywhere in existing code
@Component({ selector: 'old-row', template: `<span>{{ imo }}{{ selected ? ' *' : '' }}</span><button (click)="pick.emit(imo)">pick</button>` })
class OldRow {
  @Input({ required: true }) imo!: string;
  @Input({ transform: booleanAttribute }) selected = false;
  @Output() pick = new EventEmitter<string>();
}
// New style (signals): read with (), cannot be assigned from inside, can be used in computed()
@Component({ selector: 'new-row', template: `<span>{{ label() }}</span><button (click)="pick.emit(imo())">pick</button>` })
class NewRow {
  imo = input.required<string>();
  selected = input(false, { transform: booleanAttribute });
  teu = input(0, { transform: numberAttribute });
  pick = output<string>({ alias: 'picked' });
  label = computed(() => `${this.imo()} (${this.teu()} TEU)${this.selected() ? ' *' : ''}`);
}
@Component({
  selector: 'app-io', imports: [OldRow, NewRow],
  template: `<old-row imo="111" selected (pick)="onPick('old', $event)" />
             <new-row [imo]="imo()" selected teu="42" (picked)="onPick('new', $event)" />`,
})
class Io { imo = signal('222'); log: string[] = []; onPick(src: string, v: string) { this.log.push(`${src} picked ${v}`); } }

const f = TestBed.createComponent(Io); await f.whenStable();
const r = f.nativeElement as HTMLElement;
console.log(clean(r.innerHTML).replace(/\s+</g, '<'));
Array.from(r.querySelectorAll('button')).forEach(b => (b as HTMLButtonElement).click());
f.componentInstance.imo.set('333'); await f.whenStable();
r.querySelectorAll('button')[1].click();
console.log(f.componentInstance.log, '| new-row now:', r.querySelectorAll('span')[1].textContent);
```

**Real output (Angular 22.3.2 / RxJS 7.8.2 / TypeScript 6.0.3, node v24.22.1, run on the box):**

```text
<old-row imo="111" selected=""><span>111 *</span><button>pick</button></old-row><new-row selected="" teu="42"><span>222 (42 TEU) *</span><button>pick</button></new-row>
[ 'old picked 111', 'new picked 222', 'new picked 333' ] | new-row now: 333 (42 TEU) *
```

What the compiler enforces (real errors):

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r17/h_signal_input_write.err.ts:5:20 - error TS2339: Property 'set' does not exist on type 'InputSignal<string>'.

5   fix() { this.imo.set('x'); }            // error: signal inputs are read-only inside the component
                     ~~~
```

**Real compiler output (`ngc` / `tsc` 6.0.3 on the box):**

```text
t/r17/i_required_missing.err.ts:4:61 - error NG8008: Required input 'imo' from component Row must be specified.

4 @Component({ selector: 'x-app', imports: [Row], template: `<x-row />` })   // forgot [imo]
                                                              ~~~~~
```

| | `@Input()` / `@Output()` (decorators) | `input()` / `output()` (signals) |
|---|---|---|
| Read | `this.imo` | `this.imo()` |
| Required | `@Input({ required: true }) imo!: string` | `input.required<string>()`; missing binding -> NG8008 at build time |
| Transform | `@Input({ transform: booleanAttribute })` | `input(false, { transform: booleanAttribute })` |
| Alias | `@Input('alias')` / `@Output('alias')` | `{ alias: 'picked' }` (the parent uses `(picked)`) |
| Write from inside | Allowed (a source of bugs) | Not allowed (TS2339, real error above); use `model()` for two-way |
| Derived values | `ngOnChanges` or a setter | `computed(() => ...)` (the `label` above) |
| Output type | `EventEmitter` (an RxJS `Subject`) | `OutputEmitterRef` (lighter; not an Observable; `outputFromObservable` / `outputToObservable` convert) |

**`booleanAttribute` / `numberAttribute`:** turn plain HTML attributes into real values. `selected` (empty string) becomes `true`, and `teu="42"` becomes the number `42`.

**All the ways components communicate:**
1. Parent -> child: inputs (above).
2. Child -> parent: outputs (above).
3. Two-way: `model()` (R16 §7).
4. Parent calls a child's method: `viewChild(ChildType)` then `child().method()`.
5. Siblings or far-apart components: a shared service holding a signal or a `BehaviorSubject` (R19, R20).
6. Through the router: params and state (R22).

## 8. Common mistakes
1. Reading inputs or DOM in the **constructor** (inputs empty, text missing: both seen in real runs). Use `ngOnInit`/`computed` or `afterNextRender`.
2. Mutating an array and expecting a **pure** pipe to update (same reference -> no re-run). Create a new array: `items = [...items, x]`.
3. Making a pipe impure "to fix it": now it runs on every check. Prefer immutable updates or `computed()`.
4. Calling methods from templates for derived values (5 extra calls in the real run). Use `computed()` or a pure pipe.
5. Using `ViewEncapsulation.None` casually: leaks styles to the whole app.
6. Setting inputs on dynamic components by assigning `ref.instance.x = ...`: that doesn't work for signal inputs and skips change marking. Use `ref.setInput()`.
7. Forgetting `{ read: ViewContainerRef }` / `{ read: ElementRef }` on a query and getting the component/directive instead.
8. Forgetting to destroy dynamic components (and their subscriptions): a memory leak.
9. `EventEmitter` used as a general app-wide event bus: use a service instead.

## 9. Interview questions
1. **Component vs directive?** A component is a directive with a template. Directives add behaviour to existing elements.
2. **What does the `*` in `*ngIf` / `*appUnless` mean?** Sugar for wrapping the element in `<ng-template>` and binding the directive on it. The directive decides when to stamp it through `ViewContainerRef`.
3. **`TemplateRef` vs `ViewContainerRef`?** The stamp vs the place where prints are inserted.
4. **Pure vs impure pipes?** Pure pipes re-run only when inputs change by `===`; impure pipes run every check (`async`, `json`, `keyvalue`). Real counts: 0 vs 5.
5. **Lifecycle order?** constructor -> ngOnChanges -> ngOnInit -> ngDoCheck -> AfterContentInit/Checked -> AfterViewInit/Checked -> ngOnDestroy. Static children are constructed in the parent's create pass (all constructors first), children inside `@if`/`@for` only after the parent's `ngOnInit`. `ngAfterViewInit` goes bottom-up (child before parent), and so does destroy (Leaf -> Mid -> App in the real run).
6. **Why not fetch data in the constructor?** Inputs aren't set yet (real run showed `""`), and it makes testing harder. Use `ngOnInit`, or reactive signals.
7. **How does emulated encapsulation work?** Unique `_nghost`/`_ngcontent` attributes plus rewritten selectors (`.t[_ngcontent-x]`).
8. **What is content projection? Multi-slot?** `<ng-content select="...">`; unmatched content goes to the default slot; fallback content shows when there's no match.
9. **`viewChild` vs `contentChild`?** Own template vs projected content.
10. **How do you create a component dynamically?** `vcr.createComponent(Type)`, `ref.setInput()`, `ref.destroy()`, or `NgComponentOutlet`.
11. **Signal inputs vs `@Input`?** Read-only signals, usable in `computed`, required inputs checked at compile time, transforms and aliases supported.
12. **`output()` vs `EventEmitter`?** `output()` returns a lightweight emitter (not an RxJS Subject). Interop helpers convert to and from Observables.

## 10. Scenario questions
1. **"A table shows stale totals after you push a row."** A pure pipe or `OnPush` input got a mutated array. Replace the array immutably or derive it with `computed()`.
2. **"Design a reusable card for the DMS app with a title, body, actions and a default footer."** Multi-slot `ng-content` with `select`, fallback content, and `contentChildren` for actions.
3. **"Show a different widget per tile type that the backend returns."** Map type -> component class, use `NgComponentOutlet` or `createComponent` with `setInput`, and destroy on removal.
4. **"Add a tooltip to 200 different buttons."** An attribute directive with `host` listeners, not a wrapper component.
5. **"A 3rd-party chart needs the real DOM size."** Use `afterNextRender` (browser-only, after rendering), not the constructor or `ngOnInit`.

## 11. Revision summary
- Directive = behaviour, component = directive + template. Structural directives stamp `TemplateRef`s into a `ViewContainerRef`; `*` is sugar.
- Pipes: pure = cached by input identity (0 extra runs); impure / methods run every check.
- Hooks: inputs are empty in the constructor; `ngOnInit` = first point with inputs; `AfterViewInit` and destroy go child-first. Hooks must be real class methods (added at runtime they're ignored).
- Emulated encapsulation = attribute-scoped CSS; `None` leaks; `ShadowDom` uses the browser.
- `ng-content` with `select` + fallback; `viewChild`/`contentChild` signal queries; `#ref` variables.
- Dynamic: `createComponent` + `setInput` + `destroy`, or `NgComponentOutlet`.
- `input()`/`output()`/`model()` replace `@Input`/`@Output`: read-only, type-checked, `computed`-friendly.

Practice: [day-R17-practice.md](day-R17-practice.md).
