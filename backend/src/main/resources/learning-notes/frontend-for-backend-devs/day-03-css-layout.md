# Frontend Day 3: CSS Layout (Box Model, Flexbox, Grid, Responsive Design)

**Goal:** be able to lay out any page you will meet in a full-stack job: understand how big a box really is, place things with flexbox in one direction and grid in two, and make the page adapt from a phone to a wide monitor. Java desktop developers met the same problems in Swing layout managers (BoxLayout, FlowLayout, GridBagLayout); each CSS idea is compared with them, and the layout algorithms themselves are written as small JavaScript programs that run on Node.js and print the sizes a browser would compute.

**Facts used today (from official docs, read without saving):**
- **MDN Web Docs, box model and `box-sizing`:** with `content-box` (the default) `width` sets the content only, and padding and border are added; with `border-box` `width` includes padding and border. Percentage padding and margin, even vertical ones, are relative to the containing block's width.
- **MDN, flexbox (CSS Flexible Box Layout):** free space is shared by `flex-grow` factors; overflow is removed in proportion to `flex-shrink` multiplied by `flex-basis`; `justify-content` places items on the main axis and `align-items` on the cross axis; `gap` adds space between items.
- **MDN, CSS grid:** the `fr` unit shares the space left after fixed tracks and gaps; `repeat(auto-fill, minmax(200px, 1fr))` makes as many columns as fit; `grid-template-areas` must describe rectangles.
- **MDN, media queries and `clamp()`:** `@media (min-width: 768px)` applies at widths of 768 CSS pixels and up; `clamp(min, preferred, max)` keeps a value inside a range.
- **MDN, `position`:** an absolutely positioned element is placed relative to its nearest positioned ancestor (any `position` other than `static`), or the initial containing block.

**How this note was verified:** CSS is shown in blocks marked **not run**; next to each one a JavaScript program implementing the same rule was run with node v24.22.1 and its real output is pasted below it. These programs model the main rules only (for example, they ignore minimum content sizes); where a browser does more, the text says so. Every Java equivalent was compiled with JDK 21.

## 1. The box model: content, padding, border, margin
> **In one line:** every element is a box: content inside padding inside a border, with margin outside; box-sizing decides what width means.
>
> **Picture:** a framed picture: the picture (content), the mount (padding), the frame (border) and the space to the next frame on the wall (margin).

```css
/* not run: CSS for a browser */
*, *::before, *::after { box-sizing: border-box; }   /* the reset almost every project uses */
.card { width: 300px; padding: 16px; border: 2px solid #ccc; margin: 24px; }
```

**JavaScript (how wide is the card?):**

```js
function box({ width, padding, border, margin, sizing }) {
  const content = sizing === "border-box" ? width - 2 * padding - 2 * border : width;
  const borderBox = content + 2 * padding + 2 * border;
  return { content, borderBox, spaceTaken: borderBox + 2 * margin };
}
console.log("content-box:", box({ width: 300, padding: 16, border: 2, margin: 24, sizing: "content-box" }));
console.log("border-box: ", box({ width: 300, padding: 16, border: 2, margin: 24, sizing: "border-box" }));
```

**Output:**

```text
content-box: { content: 300, borderBox: 336, spaceTaken: 384 }
border-box:  { content: 264, borderBox: 300, spaceTaken: 348 }
```

**Java equivalent:** Swing has the same idea with `Insets` (border plus padding) around the content.

```java
javax.swing.JPanel card = new javax.swing.JPanel(); // a Swing container
card.setBorder(javax.swing.BorderFactory.createEmptyBorder(16, 16, 16, 16)); // padding expressed as an empty border
java.awt.Insets in = card.getInsets(); // the space around the content
System.out.println(in.left + in.right + " px of padding inside the width"); // 32 px of padding inside the width
```


## 2. Units: px, %, em, rem, vw
> **In one line:** px is fixed, % is relative to the parent, em to the element's own font size, rem to the root font size, vw and vh to the viewport.
>
> **Picture:** measuring in centimetres, in "half the table", in "your hand width" or in "the room width".

Prefer `rem` for font sizes and spacing (users who raise their default font size get a bigger layout), `%`, `fr` and `vw` for fluid widths, and `px` for borders. `em` compounds: a 1.2em inside a 1.2em is 1.44 times the base.

**JavaScript:**

```js
const root = 16;
const toPx = (value, unit, ctx) => ({ px: value, rem: value * root, em: value * ctx.fontSize, "%": (value / 100) * ctx.parentWidth, vw: (value / 100) * ctx.viewportWidth }[unit]);
const ctx = { fontSize: 20, parentWidth: 600, viewportWidth: 1280 };
for (const [v, u] of [[24, "px"], [1.5, "rem"], [1.5, "em"], [50, "%"], [10, "vw"]]) console.log(`${v}${u}`.padEnd(7), "=", toPx(v, u, ctx), "px");
let size = root;
for (const level of [1, 2, 3]) { size *= 1.2; console.log(`nested 1.2em level ${level}:`, size.toFixed(2), "px"); }
```

**Output:**

```text
24px    = 24 px
1.5rem  = 24 px
1.5em   = 30 px
50%     = 300 px
10vw    = 128 px
nested 1.2em level 1: 19.20 px
nested 1.2em level 2: 23.04 px
nested 1.2em level 3: 27.65 px
```

**Java equivalent:**

```java
double root = 16, fontSize = 20; // the same context as the JavaScript
System.out.println(1.5 * root + " " + 1.5 * fontSize); // 24.0 30.0: rem uses the root, em uses the element
```

## 3. display: block, inline, inline-block, none
> **In one line:** block boxes stack vertically and take the full width; inline boxes flow inside a line like words; inline-block flows like a word but accepts width and height.
>
> **Picture:** paragraphs in a book (block) versus words in a sentence (inline).

`<div>`, `<p>` and headings are block by default; `<span>`, `<a>` and `<strong>` are inline, so `width` and vertical margins on them are ignored. `display: flex` and `display: grid` make an element a block on the outside and a layout container on the inside.

**JavaScript:**

```js
const defaults = { div: "block", p: "block", h1: "block", ul: "block", span: "inline", a: "inline", strong: "inline", img: "inline", button: "inline-block", input: "inline-block" };
const honours = { block: "width, height, all margins", inline: "horizontal margins and padding only", "inline-block": "width, height, all margins", none: "nothing: not rendered" };
for (const tag of ["div", "span", "button", "a"]) console.log(tag.padEnd(7), defaults[tag].padEnd(13), "->", honours[defaults[tag]]);
```

**Output:**

```text
div     block         -> width, height, all margins
span    inline        -> horizontal margins and padding only
button  inline-block  -> width, height, all margins
a       inline        -> horizontal margins and padding only
```

**Java equivalent:**

```java
javax.swing.JPanel column = new javax.swing.JPanel(); // a Swing panel
column.setLayout(new javax.swing.BoxLayout(column, javax.swing.BoxLayout.Y_AXIS)); // like block flow: children stacked vertically
System.out.println(column.getLayout().getClass().getSimpleName()); // BoxLayout
```

## 4. position: relative, absolute, fixed, sticky
> **In one line:** relative nudges an element from its normal place; absolute places it relative to the nearest positioned ancestor; fixed to the viewport; sticky scrolls until it hits an offset, then sticks.
>
> **Picture:** a sticky note on a page (absolute), on your monitor (fixed), or a bookmark that stays at the top while you scroll (sticky).

The classic bug: an absolutely positioned badge flies to the corner of the whole page because no ancestor has `position: relative`. The program finds the containing block exactly as the rule says.

**JavaScript:**

```js
function containingBlock(path) {
  for (let i = path.length - 2; i >= 0; i--) if (path[i].position !== "static") return path[i].name;
  return "initial containing block (the page)";
}
const withRelative = [{ name: "body", position: "static" }, { name: "div.card", position: "relative" }, { name: "span.badge", position: "absolute" }];
const withoutRelative = [{ name: "body", position: "static" }, { name: "div.card", position: "static" }, { name: "span.badge", position: "absolute" }];
console.log("badge is placed inside:", containingBlock(withRelative));
console.log("badge is placed inside:", containingBlock(withoutRelative));
```

**Output:**

```text
badge is placed inside: div.card
badge is placed inside: initial containing block (the page)
```

**Java equivalent:**

```java
javax.swing.JPanel card = new javax.swing.JPanel(null); // null layout: children use absolute coordinates inside this panel
javax.swing.JLabel badge = new javax.swing.JLabel("3"); badge.setBounds(270, 4, 20, 20); card.add(badge); // like position:absolute; top:4px; right:...
System.out.println(badge.getParent() == card); // true: coordinates are relative to the parent, like a positioned ancestor
```

## 5. Flexbox: one direction at a time
> **In one line:** display:flex lays children along a main axis (row or column); justify-content spaces them on that axis and align-items aligns them across it.
>
> **Picture:** books on a shelf: how they are spread along the shelf, and whether they line up at the top, bottom or centre.

```css
/* not run: CSS for a browser */
.toolbar { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.center-me { display: flex; justify-content: center; align-items: center; min-height: 100vh; }   /* the famous centring */
```

**JavaScript (where each item starts on the main axis):**

```js
function justify(container, widths, mode) {
  const free = container - widths.reduce((a, b) => a + b, 0), n = widths.length;
  let start = 0, between = 0;
  if (mode === "flex-end") start = free;
  else if (mode === "center") start = free / 2;
  else if (mode === "space-between") between = n > 1 ? free / (n - 1) : 0;
  else if (mode === "space-around") { between = free / n; start = between / 2; }
  else if (mode === "space-evenly") { between = free / (n + 1); start = between; }
  const xs = []; let x = start;
  for (const w of widths) { xs.push(+x.toFixed(2)); x += w + between; }
  return xs;
}
for (const mode of ["flex-start", "flex-end", "center", "space-between", "space-around", "space-evenly"])
  console.log(mode.padEnd(14), JSON.stringify(justify(600, [100, 100, 100], mode)));
```

**Output:**

```text
flex-start     [0,100,200]
flex-end       [300,400,500]
center         [150,250,350]
space-between  [0,250,500]
space-around   [50,250,450]
space-evenly   [75,250,425]
```

**Java equivalent:** `FlowLayout` and `BoxLayout` with glue are Swing's flexbox.

```java
javax.swing.JPanel toolbar = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.CENTER, 8, 0)); // centred items with an 8 px gap
javax.swing.Box row = javax.swing.Box.createHorizontalBox(); row.add(new javax.swing.JLabel("Logo")); row.add(javax.swing.Box.createHorizontalGlue()); row.add(new javax.swing.JButton("Login")); // glue = space-between
System.out.println(row.getComponentCount()); // 3
```


## 6. flex-grow, flex-shrink, flex-basis: sharing space
> **In one line:** each item starts at its flex-basis; leftover space is shared by grow factors, and overflow is taken back in proportion to shrink times basis.
>
> **Picture:** splitting a restaurant bill: extra money shared by agreed shares, a shortfall paid back in proportion to what each ordered.

`flex: 1` means grow 1, shrink 1, basis 0, so all `flex: 1` items end up equal. A sidebar with `flex: 0 0 240px` never changes size. The program implements the main rule (real browsers also stop items at their minimum content size).

**JavaScript:**

```js
function flexSizes(container, items) {
  const used = items.reduce((s, it) => s + it.basis, 0), free = container - used;
  if (free >= 0) {
    const g = items.reduce((s, it) => s + it.grow, 0);
    return items.map((it) => +(it.basis + (g ? free * it.grow / g : 0)).toFixed(2));
  }
  const w = items.reduce((s, it) => s + it.shrink * it.basis, 0);
  return items.map((it) => +(it.basis + (w ? free * it.shrink * it.basis / w : 0)).toFixed(2));
}
console.log("sidebar + flex:1 main:", flexSizes(1000, [{ basis: 240, grow: 0, shrink: 0 }, { basis: 0, grow: 1, shrink: 1 }]));
console.log("three flex:1 items:   ", flexSizes(900, [{ basis: 0, grow: 1, shrink: 1 }, { basis: 0, grow: 1, shrink: 1 }, { basis: 0, grow: 1, shrink: 1 }]));
console.log("grow 1 and 2:         ", flexSizes(700, [{ basis: 100, grow: 1, shrink: 1 }, { basis: 300, grow: 2, shrink: 1 }]));
console.log("overflow, shrink:     ", flexSizes(400, [{ basis: 300, grow: 0, shrink: 1 }, { basis: 200, grow: 0, shrink: 1 }]));
```

**Output:**

```text
sidebar + flex:1 main: [ 240, 760 ]
three flex:1 items:    [ 300, 300, 300 ]
grow 1 and 2:          [ 200, 500 ]
overflow, shrink:      [ 240, 160 ]
```

**Java equivalent:**

```java
static double[] grow(double container, double[] basis, double[] grow) { // the growing half of the rule
    double free = container - Arrays.stream(basis).sum(), g = Arrays.stream(grow).sum(); // leftover space and total factor
    double[] out = new double[basis.length]; // final sizes
    for (int i = 0; i < out.length; i++) out[i] = basis[i] + (g == 0 ? 0 : free * grow[i] / g); // share by factor
    return out; // like GridBagConstraints.weightx in Swing
} // end grow
```

## 7. flex-wrap: lines of items
> **In one line:** with flex-wrap: wrap, items that do not fit move to a new line; each line is laid out on its own.
>
> **Picture:** words wrapping onto the next line of a paragraph.

Wrapping plus `gap` is how tag lists and card rows adapt to the width. The program breaks items into lines the way the browser does when every item keeps its basis.

**JavaScript:**

```js
function wrapLines(container, widths, gap) {
  const lines = []; let line = [], used = 0;
  for (const w of widths) {
    const need = line.length ? used + gap + w : w;
    if (line.length && need > container) { lines.push(line); line = [w]; used = w; }
    else { line.push(w); used = need; }
  }
  if (line.length) lines.push(line);
  return lines;
}
console.log(JSON.stringify(wrapLines(500, [120, 200, 150, 90, 300, 60], 10)));
console.log(JSON.stringify(wrapLines(300, [], 10)), JSON.stringify(wrapLines(100, [150], 10)));
```

**Output:**

```text
[[120,200,150],[90,300,60]]
[] [[150]]
```

**Java equivalent:**

```java
javax.swing.JPanel tags = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 10, 10)); // FlowLayout wraps like flex-wrap
System.out.println(((java.awt.FlowLayout) tags.getLayout()).getHgap()); // 10: the gap between items
```

## 8. Grid: rows and columns together
> **In one line:** display:grid defines column and row tracks; fr shares the space left after fixed tracks and gaps.
>
> **Picture:** a spreadsheet whose column widths you choose: some fixed, the rest shared out.

```css
/* not run: CSS for a browser */
.page { display: grid; grid-template-columns: 240px 1fr 2fr; gap: 16px; }
```

**JavaScript (track sizes for fixed and fr columns):**

```js
function tracks(container, spec, gap) {
  const fixed = spec.filter((s) => s.endsWith("px")).reduce((a, s) => a + parseFloat(s), 0);
  const frs = spec.filter((s) => s.endsWith("fr")).reduce((a, s) => a + parseFloat(s), 0);
  const left = Math.max(0, container - fixed - gap * (spec.length - 1));
  return spec.map((s) => +(s.endsWith("px") ? parseFloat(s) : frs ? left * parseFloat(s) / frs : 0).toFixed(2));
}
console.log(tracks(1000, ["240px", "1fr", "2fr"], 16));
console.log(tracks(1000, ["1fr", "1fr", "1fr", "1fr"], 20));
console.log(tracks(250, ["240px", "1fr"], 16), "<- no room left: the fr column shrinks to 0 (browsers use min-content)");
```

**Output:**

```text
[ 240, 242.67, 485.33 ]
[ 235, 235, 235, 235 ]
[ 240, 0 ] <- no room left: the fr column shrinks to 0 (browsers use min-content)
```

**Java equivalent:** `GridBagLayout` with `weightx` is the closest Swing match (and much more verbose).

```java
java.awt.GridBagConstraints c = new java.awt.GridBagConstraints(); // one cell's rules
c.gridx = 1; c.weightx = 2.0; c.fill = java.awt.GridBagConstraints.HORIZONTAL; // a column that takes two shares of the spare width, like 2fr
System.out.println(c.weightx); // 2.0
```


## 9. Named grid areas
> **In one line:** grid-template-areas draws the layout as text; each name must form a rectangle, and "." is an empty cell.
>
> **Picture:** a floor plan drawn with letters: H for hall, K for kitchen.

This is the most readable way to lay out a page shell. The program turns the area strings into grid lines (1-based, end exclusive, as CSS counts them) and rejects shapes that are not rectangles, as the browser does by ignoring the declaration.

**JavaScript:**

```js
function areas(rows) {
  const cells = rows.map((r) => r.trim().split(/\s+/)), found = {};
  cells.forEach((row, r) => row.forEach((name, c) => {
    if (name === ".") return;
    const a = (found[name] ??= { r0: r, c0: c, r1: r, c1: c, count: 0 });
    a.r0 = Math.min(a.r0, r); a.c0 = Math.min(a.c0, c); a.r1 = Math.max(a.r1, r); a.c1 = Math.max(a.c1, c); a.count++;
  }));
  const out = {};
  for (const [name, a] of Object.entries(found)) {
    if (a.count !== (a.r1 - a.r0 + 1) * (a.c1 - a.c0 + 1)) return `invalid: "${name}" is not a rectangle`;
    out[name] = `rows ${a.r0 + 1} / ${a.r1 + 2}, columns ${a.c0 + 1} / ${a.c1 + 2}`;
  }
  return out;
}
console.log(areas(["header header", "sidebar main", "footer footer"]));
console.log(areas(["a a", "a b", "b b"]));
```

**Output:**

```text
{
  header: 'rows 1 / 2, columns 1 / 3',
  sidebar: 'rows 2 / 3, columns 1 / 2',
  main: 'rows 2 / 3, columns 2 / 3',
  footer: 'rows 3 / 4, columns 1 / 3'
}
invalid: "a" is not a rectangle
```

**Java equivalent:**

```java
String[][] plan = {{"header", "header"}, {"sidebar", "main"}}; // the same plan as a 2D array
System.out.println(plan[1][0] + " sits in row 2, column 1"); // sidebar sits in row 2, column 1
```

## 10. Responsive grids without media queries
> **In one line:** repeat(auto-fill, minmax(200px, 1fr)) makes as many columns of at least 200px as fit, then stretches them to fill the row.
>
> **Picture:** seating guests at a long table: as many chairs as fit, then spread them evenly.

The number of columns is the largest n with n × min + (n − 1) × gap ≤ width (at least 1). This one line replaces several breakpoints for card galleries.

**JavaScript:**

```js
function autoFill(width, min, gap) {
  const n = Math.max(1, Math.floor((width + gap) / (min + gap)));
  return { columns: n, columnWidth: +((width - gap * (n - 1)) / n).toFixed(2) };
}
for (const w of [360, 768, 1024, 1440]) console.log(String(w).padStart(4), "px wide ->", autoFill(w, 200, 16));
```

**Output:**

```text
 360 px wide -> { columns: 1, columnWidth: 360 }
 768 px wide -> { columns: 3, columnWidth: 245.33 }
1024 px wide -> { columns: 4, columnWidth: 244 }
1440 px wide -> { columns: 6, columnWidth: 226.67 }
```

**Java equivalent:**

```java
static int columns(int width, int min, int gap) { return Math.max(1, (width + gap) / (min + gap)); } // integer division floors, like Math.floor
```

## 11. Media queries and mobile-first CSS
> **In one line:** write the phone layout first, then add min-width media queries for bigger screens; later matching rules override earlier ones.
>
> **Picture:** dressing in layers: a T-shirt for everyone, a jumper if it is cold, a coat if it is freezing.

```css
/* not run: CSS for a browser */
.grid { display: grid; grid-template-columns: 1fr; }                     /* phones */
@media (min-width: 768px)  { .grid { grid-template-columns: 1fr 1fr; } }   /* tablets */
@media (min-width: 1200px) { .grid { grid-template-columns: repeat(4, 1fr); } }   /* desktops */
@media (prefers-reduced-motion: reduce) { * { animation: none; } }       /* respect user settings */
```

**JavaScript (which value wins at a given width):**

```js
const rules = [{ min: null, max: null, value: "1 column" }, { min: 768, max: null, value: "2 columns" }, { min: 1200, max: null, value: "4 columns" }];
const matches = (r, w) => (r.min === null || w >= r.min) && (r.max === null || w <= r.max);
const winner = (w) => rules.filter((r) => matches(r, w)).at(-1).value;
for (const w of [375, 767, 768, 1199, 1200, 1920]) console.log(String(w).padStart(4), "->", winner(w));
```

**Output:**

```text
 375 -> 1 column
 767 -> 1 column
 768 -> 2 columns
1199 -> 2 columns
1200 -> 4 columns
1920 -> 4 columns
```

**Java equivalent:** the closest idea is Spring profiles: later, more specific configuration overrides the default.

```java
NavigableMap<Integer, String> breakpoints = new TreeMap<>(Map.of(0, "1 column", 768, "2 columns", 1200, "4 columns")); // min-width to layout
System.out.println(breakpoints.floorEntry(1199).getValue()); // 2 columns: the largest breakpoint not above the width
```


## 12. Stacking: z-index and stacking contexts
> **In one line:** z-index orders positioned elements within the same stacking context; a parent with opacity < 1, transform or z-index creates a new context that its children cannot escape.
>
> **Picture:** sheets of paper in folders: you can reorder sheets inside a folder, but a sheet cannot rise above a folder lying on top of its own folder.

The famous bug: a modal with `z-index: 9999` still appears under the header because the modal sits inside a parent with `transform` (its own stacking context) whose z-index is lower than the header's. The program compares paint order using the chain of contexts.

**JavaScript:**

```js
function paintKey(chain) { return chain.map((c) => c.z); }
function above(a, b) {
  const ka = paintKey(a), kb = paintKey(b);
  for (let i = 0; i < Math.min(ka.length, kb.length); i++) if (ka[i] !== kb[i]) return ka[i] > kb[i];
  return ka.length > kb.length;
}
const header = [{ name: "header", z: 10 }];
const modal = [{ name: "main (transform: creates a context)", z: 1 }, { name: "modal", z: 9999 }];
console.log("modal above header?", above(modal, header));
const modalMovedToBody = [{ name: "modal (in body)", z: 9999 }];
console.log("after moving the modal to <body>:", above(modalMovedToBody, header));
```

**Output:**

```text
modal above header? false
after moving the modal to <body>: true
```

**Java equivalent:**

```java
javax.swing.JLayeredPane layers = new javax.swing.JLayeredPane(); // Swing's z-order container
layers.add(new javax.swing.JLabel("header"), Integer.valueOf(10)); layers.add(new javax.swing.JLabel("modal"), javax.swing.JLayeredPane.MODAL_LAYER); // MODAL_LAYER is 200
System.out.println(javax.swing.JLayeredPane.MODAL_LAYER); // 200
```

This is why UI libraries render modals in a "portal" attached to `<body>`, and why HTML now has a native `<dialog>` element whose `showModal()` puts it in the browser's top layer above everything.

## 13. Custom properties and clamp()
> **In one line:** CSS variables (--brand: #0d6efd) are inherited values read with var(--brand, fallback); clamp(min, preferred, max) makes fluid sizes that stay in range.
>
> **Picture:** a company colour defined once in a style guide and used everywhere.

Custom properties cascade and can change at run time (themes, dark mode). `clamp(1rem, 2.5vw, 2rem)` gives a heading that grows with the window but never below 16px or above 32px.

**JavaScript:**

```js
function resolveVar(name, scopes, fallback) {
  for (let i = scopes.length - 1; i >= 0; i--) if (name in scopes[i]) return scopes[i][name];
  return fallback;
}
const scopes = [{ "--brand": "#0d6efd", "--radius": "8px" }, { "--brand": "#198754" }];
console.log(resolveVar("--brand", scopes, "black"), resolveVar("--radius", scopes, "0"), resolveVar("--shadow", scopes, "none"));
const clamp = (min, preferred, max) => Math.min(Math.max(preferred, min), max);
for (const vw of [320, 800, 1600]) console.log(`viewport ${vw}px: font-size`, clamp(16, 0.025 * vw, 32), "px");
```

**Output:**

```text
#198754 8px none
viewport 320px: font-size 16 px
viewport 800px: font-size 20 px
viewport 1600px: font-size 32 px
```

**Java equivalent:**

```java
Properties theme = new Properties(new Properties()); // nested defaults are Java's version of inherited variables
theme.setProperty("--brand", "#198754"); // the inner scope overrides
System.out.println(theme.getProperty("--brand") + " " + theme.getProperty("--shadow", "none")); // #198754 none
```

## 14. Organising CSS in a real project
> **In one line:** pick one convention and stick to it; the goal is to avoid specificity wars and accidental global changes.
>
> **Picture:** naming rules for packages and classes in a big Java codebase.

| Approach | Idea | Java analogy |
|---|---|---|
| BEM naming | .card__title--large: block, element, modifier in the class name | package and class naming conventions |
| CSS Modules | class names are made unique per file at build time | package-private classes |
| utility classes (Tailwind) | small single-purpose classes in the markup: flex gap-4 p-2 | small composable helper methods |
| component libraries | ready-made styled components (Material UI, Bootstrap) | a framework such as Spring Boot starters |
| CSS-in-JS | styles written in JavaScript next to the component | annotations next to the code they configure |
| design tokens | colours and spacing as variables shared by design and code | constants in one configuration class |

## 15. Java habits that hurt layouts
> **In one line:** backend instincts that make CSS painful.
>
> **Picture:** assembling furniture without reading which way the boards face.

| Java habit | CSS reality | Do this instead |
|---|---|---|
| fixed sizes everywhere | screens range from 320px to 2560px | fluid units, fr, minmax, clamp |
| absolute coordinates like a null layout | content length changes with data and language | flexbox and grid |
| width means the whole box | content-box adds padding and border | box-sizing: border-box globally |
| more specific beats a bug | specificity wars grow forever | classes only; no ids in CSS |
| z-index: 99999 fixes it | stacking contexts trap children | find the context; use dialog or a portal |
| margins between items | margins collapse and leak | gap in flex and grid |
| desktop first | most traffic is mobile | mobile-first min-width queries |
| pixels for fonts | users set larger default fonts | rem |
| one big stylesheet | global names collide | CSS Modules or BEM |
| tables for layout | tables are for data | grid |
| test on one monitor | layouts break at other widths | DevTools device mode; resize |
| hide overflow to fix scrollbars | content gets cut off | find the overflowing child |

## 16. Scenarios: what would you do?
> **In one line:** twelve layout situations and the fix.
>
> **Picture:** a layout clinic with twelve patients.

| # | Situation | Cause | Fix |
|---|---|---|---|
| 1 | A card is 36px wider than its width | content-box sizing | border-box |
| 2 | Centre a login box on the page | needs two-axis centring | display:grid; place-items:center on the parent |
| 3 | Header with logo left, buttons right | one-dimensional row | flex with justify-content: space-between |
| 4 | Card gallery from 1 to 4 columns | needs breakpoints | repeat(auto-fill, minmax(240px, 1fr)) |
| 5 | Sidebar shrinks when the main text is long | flex-shrink default 1 | flex: 0 0 240px on the sidebar |
| 6 | Badge appears at the page corner | no positioned ancestor | position: relative on the card |
| 7 | Modal behind the header | stacking context from transform | render the modal in body or use dialog |
| 8 | Horizontal scrollbar on phones | a fixed-width child or 100vw with a scrollbar | max-width: 100%; avoid 100vw widths |
| 9 | Footer floats mid-screen on short pages | body not full height | grid with min-height: 100vh and 1fr main row |
| 10 | Equal-height columns | content lengths differ | flex or grid rows stretch by default |
| 11 | Text too big on phones, too small on monitors | fixed font size | clamp() with rem and vw |
| 12 | Dark mode | colours hard-coded | custom properties plus prefers-color-scheme |

## 17. Interview questions on today
> **In one line:** layout questions full-stack candidates get.
>
> **Picture:** a whiteboard with boxes on it.

**Q1. Explain the box model.**

<details><summary>Answer</summary>

Content, padding, border, margin; with content-box, width is the content only; with border-box it includes padding and border.

</details>

**Q2. Flexbox or grid?**

<details><summary>Answer</summary>

Flexbox for one direction (toolbars, rows of items); grid for two dimensions (page shells, galleries); they combine well.

</details>

**Q3. How do you centre a div?**

<details><summary>Answer</summary>

On the parent: display:flex with justify-content and align-items center, or display:grid with place-items:center.

</details>

**Q4. What does flex: 1 mean?**

<details><summary>Answer</summary>

flex-grow 1, flex-shrink 1, flex-basis 0, so siblings with flex: 1 share space equally.

</details>

**Q5. What is an fr?**

<details><summary>Answer</summary>

A share of the space left in the grid container after fixed tracks and gaps.

</details>

**Q6. What is mobile-first?**

<details><summary>Answer</summary>

Base styles for small screens, then min-width media queries that add layout for larger screens.

</details>

**Q7. Why does z-index not work?**

<details><summary>Answer</summary>

The element is not positioned, or it is inside a stacking context whose own order is lower.

</details>

**Q8. em versus rem?**

<details><summary>Answer</summary>

em is relative to the element font size and compounds when nested; rem is relative to the root font size.

</details>

## 18. What to practise next
> **In one line:** solve the Day 3 set, then JavaScript itself.
>
> **Picture:** the walls are up; now the wiring.

Practice set: [Day 3 practice problems](day-03-practice-problems.md). Previous: [Day 2](day-02-html-and-accessibility.md). Next: [Day 4: JavaScript core](day-04-javascript-core.md). Track index: [INDEX](INDEX.md).
