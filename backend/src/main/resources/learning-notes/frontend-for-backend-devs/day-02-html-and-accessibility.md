# Frontend Day 2: HTML and Accessibility Essentials

**Goal:** write HTML that means something: the right element for each job, a correct document skeleton, labels on every input, sensible headings, keyboard support and enough colour contrast, so the page works for screen-reader and keyboard users and for search engines. Each idea is compared with a Java habit, and every rule that can be computed is computed by a small JavaScript program that runs on Node.js.

**Facts used today (from official docs, read without saving):**
- **WCAG 2.2 (W3C Recommendation, current version dated 12 December 2024):** text needs a contrast ratio of at least 4.5:1 (level AA), large-scale text (at least 18 point, or 14 point bold) at least 3:1, and 7:1 for level AAA; contrast ratio is (L1 + 0.05) / (L2 + 0.05) with L1 the lighter relative luminance; pointer targets should be at least 24 by 24 CSS pixels (2.5.8, AA).
- **W3C "Using ARIA", first rule:** if a native HTML element with the needed semantics and behaviour exists, use it instead of adding ARIA to a generic element.
- **MDN Web Docs (HTML elements, tabindex, label, alt):** a positive `tabindex` is visited before elements with 0 or native focusability, in ascending order; `tabindex="-1"` makes an element focusable by script but not by Tab; `alt=""` marks an image as decorative.
- **HTML Living Standard (WHATWG):** `<button>` is activated by Enter and Space, a link by Enter; void elements such as `<input>`, `<img>` and `<br>` have no end tag.

**How this note was verified:** HTML is shown in blocks marked **not run** (it needs a browser); every rule is also implemented as a JavaScript program that was run with node v24.22.1, with its real output pasted below it. Every Java equivalent was compiled with JDK 21.

## 1. Semantic HTML: elements are types
> **In one line:** choosing header, nav, main, article, button and friends is like choosing the right Java type: it tells tools what the thing is.
>
> **Picture:** labelled drawers in a workshop instead of one big box marked "stuff".

A `<div>` with a click handler looks like a button but is not one: it cannot be focused with Tab, Enter does nothing, and a screen reader says nothing useful. Java has the same idea: `List<Order>` says more than `Object`.

```html
<!-- not run: HTML for a browser -->
<header><nav aria-label="Main"><a href="/">Home</a> <a href="/orders">Orders</a></nav></header>
<main>
  <h1>Orders</h1>
  <article><h2>Order 1042</h2><p>2 items</p><button type="button">Cancel order</button></article>
</main>
<footer>Contact support</footer>
```

**JavaScript (the implicit role each element gets, as screen readers see it):**

```js
const implicitRole = { header: "banner", nav: "navigation", main: "main", footer: "contentinfo", article: "article",
  aside: "complementary", button: "button", a: "link (with href)", ul: "list", li: "listitem", h1: "heading level 1", div: "generic (no meaning)", span: "generic (no meaning)" };
for (const tag of ["header", "nav", "main", "article", "button", "div", "footer"]) console.log(`<${tag}>`.padEnd(10), "->", implicitRole[tag]);
```

**Output:**

```text
<header>   -> banner
<nav>      -> navigation
<main>     -> main
<article>  -> article
<button>   -> button
<div>      -> generic (no meaning)
<footer>   -> contentinfo
```

**Java equivalent:**

```java
enum Role { BANNER, NAVIGATION, MAIN, CONTENTINFO, BUTTON, GENERIC } // a closed set of meanings, like ARIA roles
Map<String, Role> implicit = Map.of("header", Role.BANNER, "main", Role.MAIN, "div", Role.GENERIC); // tag to role
System.out.println(implicit.get("div")); // GENERIC: a div tells assistive technology nothing
```


## 2. The document skeleton
> **In one line:** doctype, html lang, meta charset, meta viewport and a title are the five lines every page needs.
>
> **Picture:** the cover page of a report: title, language and format before any content.

```html
<!-- not run: HTML for a browser -->
<!doctype html>                                     <!-- standards mode, not quirks mode -->
<html lang="en">                                    <!-- screen readers pick the right voice -->
<head>
  <meta charset="utf-8">                            <!-- text encoding -->
  <meta name="viewport" content="width=device-width, initial-scale=1">   <!-- phones use the real width -->
  <title>Orders · Shop</title>                      <!-- tab title, bookmarks, search results -->
</head>
```

**JavaScript (a tiny linter for the skeleton):**

```js
function lintHead(html) {
  const rules = [[/^<!doctype html>/i, "doctype"], [/<html[^>]* lang="[a-z-]+"/i, "html lang"], [/<meta charset="utf-8">/i, "meta charset"],
    [/<meta name="viewport"[^>]*width=device-width/i, "meta viewport"], [/<title>[^<]+<\/title>/i, "title"]];
  return rules.filter(([re]) => !re.test(html.trim())).map(([, name]) => "missing " + name);
}
console.log(lintHead('<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Shop</title></head></html>'));
console.log(lintHead("<html><head><title></title></head></html>"));
```

**Output:**

```text
[]
[
  'missing doctype',
  'missing html lang',
  'missing meta charset',
  'missing meta viewport',
  'missing title'
]
```

**Java equivalent:** the same kind of rule list, like a Checkstyle or Maven Enforcer rule set.

```java
Map<String, java.util.regex.Pattern> rules = Map.of("doctype", java.util.regex.Pattern.compile("^<!doctype html>", java.util.regex.Pattern.CASE_INSENSITIVE)); // rule name to pattern
String page = "<html></html>"; // input
rules.forEach((name, re) -> { if (!re.matcher(page).find()) System.out.println("missing " + name); }); // missing doctype
```


## 3. Headings make the outline
> **In one line:** one h1 per page, then h2, h3 without skipping levels; screen-reader users jump between headings like you jump between methods in an IDE outline.
>
> **Picture:** the table of contents of a book: chapter, section, subsection.

Headings are for structure, not size; use CSS for size. Skipping from `<h2>` to `<h4>` makes the outline look like something is missing. The program prints an outline and flags skipped levels.

**JavaScript:**

```js
function outline(headings) {
  let prev = 0;
  for (const [level, text] of headings) {
    const warn = level > prev + 1 ? `   <- skipped from h${prev || "(start)"} to h${level}` : "";
    console.log("  ".repeat(level - 1) + `h${level} ${text}` + warn);
    prev = level;
  }
}
outline([[1, "Orders"], [2, "Open orders"], [3, "Order 1042"], [2, "Closed orders"], [4, "Order 977"]]);
```

**Output:**

```text
h1 Orders
  h2 Open orders
    h3 Order 1042
  h2 Closed orders
      h4 Order 977   <- skipped from h2 to h4
```

**Java equivalent:**

```java
static List<Integer> skips(int[] levels) { // indexes where a level jumps by more than one
    List<Integer> out = new ArrayList<>(); int prev = 0; // the outline starts above h1
    for (int i = 0; i < levels.length; i++) { if (levels[i] > prev + 1) out.add(i); prev = levels[i]; } // compare with the previous heading
    return out; // flagged positions
} // end skips
```

## 4. Links versus buttons
> **In one line:** a link goes somewhere (href); a button does something (an action); each has keyboard behaviour built in.
>
> **Picture:** a signpost versus a light switch.

Users expect a link to open in a new tab with a middle-click and to activate with Enter; a button activates with Enter and Space. A `<div onclick>` does neither. In a form, a `<button>` without `type` is a submit button, which surprises people: write `type="button"` for actions.

**JavaScript:**

```js
const activates = { a: ["Enter"], button: ["Enter", "Space"], "div with onclick": [] };
for (const [el, keys] of Object.entries(activates)) console.log(el.padEnd(18), keys.length ? keys.join(" and ") : "nothing (not focusable either)");
const defaultType = (attrs) => attrs.type ?? "submit";
console.log("button with no type inside a form:", defaultType({}));
```

**Output:**

```text
a                  Enter
button             Enter and Space
div with onclick   nothing (not focusable either)
button with no type inside a form: submit
```

**Java equivalent:**

```java
javax.swing.JButton b = new javax.swing.JButton("Cancel order"); // Swing buttons get keyboard support from the toolkit
b.setMnemonic('C'); // Alt+C activates it, like Enter and Space on an HTML button
System.out.println(b.getText() + " focusable=" + b.isFocusable()); // Cancel order focusable=true
```

## 5. Forms: every input needs a label
> **In one line:** a visible label tied to the input (for and id, or wrapping) gives the input its accessible name and a bigger click target.
>
> **Picture:** name tags at a conference: without one, nobody knows who you are.

```html
<!-- not run: HTML for a browser -->
<form action="/api/orders/search" method="get">
  <label for="q">Search orders</label>
  <input id="q" name="q" type="search" autocomplete="off" required>
  <label><input type="checkbox" name="open"> Only open orders</label>
  <button type="submit">Search</button>
</form>
```

The accessible name of an input comes from, in order: `aria-labelledby`, `aria-label`, an associated `<label>`, then `title` and `placeholder` as weak fallbacks. A placeholder alone disappears when you type, so it is not a label.

**JavaScript (a simplified accessible-name calculation):**

```js
function accessibleName(el, byId) {
  const fromIds = (el.labelledby ?? []).map((id) => byId[id]).filter(Boolean).join(" ").trim();
  return fromIds || el.ariaLabel?.trim() || el.label?.trim() || el.title?.trim() || el.placeholder?.trim() || "";
}
const byId = { h: "Shipping", s: "address" };
console.log(JSON.stringify(accessibleName({ label: "Search orders" }, byId)));
console.log(JSON.stringify(accessibleName({ labelledby: ["h", "s"], label: "ignored" }, byId)));
console.log(JSON.stringify(accessibleName({ ariaLabel: "  ", placeholder: "Email" }, byId)));
console.log(JSON.stringify(accessibleName({}, byId)), "<- an input nobody can identify");
```

**Output:**

```text
"Search orders"
"Shipping address"
"Email"
"" <- an input nobody can identify
```

**Java equivalent:**

```java
javax.swing.JLabel label = new javax.swing.JLabel("Search orders"); // Swing does the same with setLabelFor
javax.swing.JTextField field = new javax.swing.JTextField(20); // the input
label.setLabelFor(field); // assistive technology now reads "Search orders" for the field
System.out.println(label.getLabelFor() == field); // true
```


## 6. Images and alt text
> **In one line:** informative images need alt text that says what matters; decorative images get alt="" so screen readers skip them; a missing alt is an error.
>
> **Picture:** describing a photo to a friend on the phone: what matters, not every pixel.

`alt="chart"` is useless; `alt="Orders grew from 120 to 300 between January and June"` carries the information. An icon inside a button labelled with text is decorative. The checker below sorts images into three cases, the same split linting tools use.

**JavaScript:**

```js
function altCheck(img) {
  if (!("alt" in img)) return "error: missing alt";
  if (img.alt === "") return "decorative: skipped by screen readers";
  if (/^(image|picture|photo|icon|img)$/i.test(img.alt.trim()) || /\.(png|jpe?g|svg)$/i.test(img.alt)) return "warning: alt says nothing";
  return "ok: " + img.alt;
}
for (const img of [{ src: "logo.svg", alt: "Shop home" }, { src: "divider.png", alt: "" }, { src: "chart.png" }, { src: "x.png", alt: "image" }, { src: "y.png", alt: "y.png" }]) console.log(img.src.padEnd(12), altCheck(img));
```

**Output:**

```text
logo.svg     ok: Shop home
divider.png  decorative: skipped by screen readers
chart.png    error: missing alt
x.png        warning: alt says nothing
y.png        warning: alt says nothing
```

**Java equivalent:**

```java
record Img(String src, String alt) {} // alt == null means the attribute is missing
static String check(Img i) { return i.alt() == null ? "error: missing alt" : i.alt().isEmpty() ? "decorative" : "ok: " + i.alt(); } // null versus empty matters
```

Note the Java parallel: a missing `alt` is like `null`, and `alt=""` is like an empty string. They mean different things, and a check like `if (!img.alt)` in JavaScript wrongly treats both as missing.

## 7. ARIA: the first rule is to avoid it
> **In one line:** ARIA attributes add roles and states for assistive technology but no behaviour; prefer native elements, and use ARIA for widgets HTML lacks (tabs, menus, live updates).
>
> **Picture:** a costume: it changes how something looks to others, not what it can do.

`<div role="button">` still needs `tabindex="0"`, a keydown handler for Enter and Space, and focus styles; a real `<button>` has all of that. Use ARIA for state: `aria-expanded="true"` on a disclosure button, `aria-current="page"` on the current navigation link, `aria-invalid` on a bad input. Its values are strings, so `aria-expanded="false"` is not the same as removing it.

**JavaScript:**

```js
function divButtonWork(attrs) {
  const missing = [];
  if (attrs.role !== "button") missing.push('role="button"');
  if (attrs.tabindex !== "0") missing.push('tabindex="0"');
  if (!attrs.onkeydown) missing.push("Enter and Space key handling");
  if (!attrs.focusStyle) missing.push("visible focus style");
  return missing;
}
console.log("a div pretending to be a button still needs:", divButtonWork({ onclick: true }));
console.log("a <button> needs:", []);
const toggle = (attrs) => ({ ...attrs, "aria-expanded": attrs["aria-expanded"] === "true" ? "false" : "true" });
let menuButton = { "aria-expanded": "false", "aria-controls": "menu1" };
menuButton = toggle(menuButton); console.log(menuButton);
menuButton = toggle(menuButton); console.log(menuButton);
```

**Output:**

```text
a div pretending to be a button still needs: [
  'role="button"',
  'tabindex="0"',
  'Enter and Space key handling',
  'visible focus style'
]
a <button> needs: []
{ 'aria-expanded': 'true', 'aria-controls': 'menu1' }
{ 'aria-expanded': 'false', 'aria-controls': 'menu1' }
```

**Java equivalent:**

```java
javax.accessibility.AccessibleContext ctx = new javax.swing.JButton("Menu").getAccessibleContext(); // Java has its own accessibility API
System.out.println(ctx.getAccessibleRole()); // push button: the role comes with the native component, like a native HTML element
```

## 8. Keyboard and focus: the tab order
> **In one line:** Tab moves through focusable elements in document order; a positive tabindex jumps the queue (avoid it), 0 adds an element in order, -1 removes it from Tab but allows focus().
>
> **Picture:** a queue at a counter where people with a numbered ticket go first, and everyone else goes in arrival order.

Never remove the focus outline without a replacement (`:focus-visible` styles). Modals must move focus inside and return it on close. The program computes the Tab order exactly as browsers do.

**JavaScript:**

```js
function tabOrder(els) {
  const focusable = els.map((e, i) => ({ ...e, i })).filter((e) => e.tabindex !== null && e.tabindex >= 0);
  const positive = focusable.filter((e) => e.tabindex > 0).sort((a, b) => a.tabindex - b.tabindex || a.i - b.i);
  const zero = focusable.filter((e) => e.tabindex === 0);
  return [...positive, ...zero].map((e) => e.name);
}
console.log(tabOrder([
  { name: "logo link", tabindex: 0 }, { name: "search", tabindex: 2 }, { name: "menu (div)", tabindex: null },
  { name: "skip link", tabindex: 1 }, { name: "hidden panel", tabindex: -1 }, { name: "submit", tabindex: 0 }, { name: "help", tabindex: 2 },
]).join(" -> "));
```

**Output:**

```text
skip link -> search -> help -> logo link -> submit
```

**Java equivalent:**

```java
java.awt.FocusTraversalPolicy policy = new javax.swing.LayoutFocusTraversalPolicy(); // Swing orders focus by layout, like document order
System.out.println(policy.getClass().getSimpleName()); // LayoutFocusTraversalPolicy
```

## 9. Colour contrast, computed
> **In one line:** contrast ratio = (L1 + 0.05) / (L2 + 0.05) using relative luminance; AA needs 4.5:1 for normal text and 3:1 for large text.
>
> **Picture:** reading a sign at dusk: grey on grey vanishes, black on white never does.

Relative luminance linearises each sRGB channel and weights green most, because eyes are most sensitive to it. Light grey `#999` on white fails AA for body text; `#767676` is about the lightest grey that passes on white.

**JavaScript:**

```js
function luminance(hex) {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
function contrast(a, b) {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}
for (const [fg, bg] of [["#000000", "#ffffff"], ["#767676", "#ffffff"], ["#999999", "#ffffff"], ["#ffffff", "#0d6efd"]]) {
  const r = contrast(fg, bg);
  console.log(fg, "on", bg, r.toFixed(2) + ":1", r >= 4.5 ? "AA text ok" : r >= 3 ? "large text only" : "fails");
}
```

**Output:**

```text
#000000 on #ffffff 21.00:1 AA text ok
#767676 on #ffffff 4.54:1 AA text ok
#999999 on #ffffff 2.85:1 fails
#ffffff on #0d6efd 4.50:1 AA text ok
```

**Java equivalent:**

```java
static double lum(int rgb) { // the same formula in Java
    double[] c = {(rgb >> 16 & 255) / 255.0, (rgb >> 8 & 255) / 255.0, (rgb & 255) / 255.0}; // channels 0..1
    for (int i = 0; i < 3; i++) c[i] = c[i] <= 0.04045 ? c[i] / 12.92 : Math.pow((c[i] + 0.055) / 1.055, 2.4); // linearise
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]; // weighted sum
} // end lum
```

## 10. Escaping text: HTML injection is the frontend SQL injection
> **In one line:** any user text put into HTML must be escaped (& < > " '), exactly like binding SQL parameters; frameworks do it for you unless you bypass them.
>
> **Picture:** putting a stranger's letter in a sealed envelope instead of reading it out loud as your own words.

`el.innerHTML = "<p>" + name + "</p>"` runs any `<img onerror=...>` the user typed. `textContent`, React's `{name}` and Thymeleaf's `th:text` all escape. Escape `&` first, or you double-escape everything else.

**JavaScript:**

```js
const escapeHtml = (s) => s.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;").replaceAll('"', "&quot;").replaceAll("'", "&#39;");
const name = '<img src=x onerror="alert(1)"> & Co';
console.log(escapeHtml(name));
const wrongOrder = (s) => s.replaceAll("<", "&lt;").replaceAll("&", "&amp;");
console.log(wrongOrder("<b>"), "<- & escaped last turns &lt; into &amp;lt;");
```

**Output:**

```text
&lt;img src=x onerror=&quot;alert(1)&quot;&gt; &amp; Co
&amp;lt;b> <- & escaped last turns &lt; into &amp;lt;
```

**Java equivalent:**

```java
static String escape(String s) { // Spring has HtmlUtils.htmlEscape; this is the idea
    StringBuilder b = new StringBuilder(); // output
    for (char ch : s.toCharArray()) b.append(switch (ch) { case '&' -> "&amp;"; case '<' -> "&lt;"; case '>' -> "&gt;"; case '"' -> "&quot;"; case '\'' -> "&#39;"; default -> String.valueOf(ch); }); // one pass, no order problem
    return b.toString(); // escaped
} // end escape
```

## 11. Tables and lists
> **In one line:** use table for tabular data with th and caption, and ul or ol for lists; screen readers announce sizes and headers.
>
> **Picture:** a spreadsheet with column titles versus a pile of numbers.

```html
<!-- not run: HTML for a browser -->
<table>
  <caption>Orders this week</caption>
  <thead><tr><th scope="col">Order</th><th scope="col">Status</th><th scope="col">Total</th></tr></thead>
  <tbody><tr><th scope="row">1042</th><td>Shipped</td><td>₹1,200</td></tr></tbody>
</table>
<ol><li>Pick items</li><li>Pay</li><li>Track</li></ol>
```

**JavaScript (what a screen reader can say about a cell, given the header cells):**

```js
const headers = ["Order", "Status", "Total"];
const rows = [["1042", "Shipped", "₹1,200"], ["1043", "Packed", "₹540"]];
const announce = (r, c) => `${headers[c]}: ${rows[r][c]}, row ${r + 1} of ${rows.length}, order ${rows[r][0]}`;
console.log(announce(1, 1));
console.log(announce(0, 2));
```

**Output:**

```text
Status: Packed, row 2 of 2, order 1043
Total: ₹1,200, row 1 of 2, order 1042
```

**Java equivalent:**

```java
javax.swing.JTable table = new javax.swing.JTable(new Object[][] {{"1042", "Shipped"}}, new Object[] {"Order", "Status"}); // column names act as th
System.out.println(table.getColumnName(1) + ": " + table.getValueAt(0, 1)); // Status: Shipped
```


## 12. Dynamic content: live regions and focus after changes
> **In one line:** when content changes without a page load (toasts, validation errors, search results), announce it with aria-live or move focus to it.
>
> **Picture:** a station announcement: polite ones wait for a pause, urgent ones interrupt.

`aria-live="polite"` waits until the screen reader is idle; `role="alert"` (assertive) interrupts. Use assertive sparingly. The simulation shows a polite queue and an interrupting alert.

**JavaScript:**

```js
function speak(events) {
  const spoken = []; let queue = [];
  for (const [kind, msg] of events) {
    if (kind === "assertive") { queue = []; spoken.push("!! " + msg); }
    else if (kind === "polite") queue.push(msg);
    else if (kind === "idle") { spoken.push(...queue); queue = []; }
  }
  return spoken;
}
console.log(speak([["polite", "3 results"], ["polite", "Saved"], ["assertive", "Session expired"], ["polite", "Filter applied"], ["idle"]]));
```

**Output:**

```text
[ '!! Session expired', 'Filter applied' ]
```

**Java equivalent:**

```java
Deque<String> polite = new ArrayDeque<>(); // queued announcements
polite.add("3 results"); polite.clear(); // an assertive message clears the queue
polite.add("Filter applied"); System.out.println(polite); // [Filter applied]
```

## 13. Testing accessibility
> **In one line:** automated checks find about a third of problems; keyboard-only and screen-reader passes find the rest.
>
> **Picture:** a smoke detector plus a walk-through inspection.

| Check | How | Java world equivalent |
|---|---|---|
| automated rules | axe DevTools, Lighthouse, eslint-plugin-jsx-a11y (not run here) | SpotBugs or SonarQube rules |
| keyboard only | unplug the mouse; Tab, Shift+Tab, Enter, Space, Escape | an integration test of the happy path |
| screen reader | NVDA (Windows), VoiceOver (macOS and iOS), TalkBack (Android) | exploratory testing |
| zoom to 200 percent | browser zoom; nothing should be cut off | testing with a small heap |
| contrast | DevTools colour picker shows the ratio | a unit test of a formula |
| component tests | Testing Library queries by role and label (Day 11) | testing through the public API |

## 14. Java habits that hurt accessibility
> **In one line:** backend instincts that lead to inaccessible pages.
>
> **Picture:** building a house with no ramp because you always take the stairs.

| Java habit | Frontend reality | Do this instead |
|---|---|---|
| any type will do if it works | div buttons fail keyboard and screen readers | use native button, a, input |
| labels are cosmetic | inputs without labels have no name | label for every input |
| null and empty are the same | alt missing and alt="" differ | alt="" for decorative images |
| format output with string concatenation | innerHTML with user text is XSS | textContent or framework binding |
| UI testing means clicking | many users never use a mouse | test with the keyboard |
| headings are just bold text | headings are the navigation outline | one h1, no skipped levels |
| colour shows status | colour-blind users miss it | add text or icons with labels |
| logs explain errors | users need errors next to the field | aria-describedby and aria-invalid |
| tabindex like z-index | positive tabindex breaks order | only 0 and -1 |
| outline: none looks clean | keyboard users get lost | style :focus-visible |
| one big form method | long forms overwhelm | fieldset and legend groups |
| English only | lang tells voices what to read | set lang on html |

## 15. Scenarios: what would you do?
> **In one line:** twelve accessibility situations from real projects.
>
> **Picture:** a walk-through with an accessibility auditor.

| # | Situation | Cause | Fix |
|---|---|---|---|
| 1 | Screen reader says "button" with no name | icon-only button | aria-label or visually hidden text |
| 2 | Tab skips the custom dropdown | div without tabindex | use select, or a full ARIA pattern |
| 3 | Form error appears but users miss it | no announcement | aria-describedby plus a polite live region |
| 4 | Grey placeholder text is the only label | placeholder as label | visible label element |
| 5 | Audit fails contrast on links | light blue on white | darken to at least 4.5:1 |
| 6 | Modal opens but focus stays behind it | focus not moved | use dialog with showModal, or move focus and trap it |
| 7 | Users cannot tell which tab is active | colour only | aria-selected plus a visual indicator |
| 8 | A chart image has alt="chart" | useless alt | describe the trend, link a data table |
| 9 | Tab order jumps around the page | positive tabindex values | remove them; fix DOM order |
| 10 | Zoomed page cuts off the menu | fixed pixel heights | flexible layout (Day 3) |
| 11 | Search results update silently | no live region | announce "12 results" politely |
| 12 | User name with <script> breaks the page | unescaped output | escape or textContent |

## 16. Interview questions on today
> **In one line:** what interviewers ask about HTML and accessibility.
>
> **Picture:** a short oral exam.

**Q1. Why use semantic HTML?**

<details><summary>Answer</summary>

Elements carry meaning and behaviour: keyboard support, roles for screen readers, structure for search engines, and less code.

</details>

**Q2. div with onclick or button?**

<details><summary>Answer</summary>

button: focusable, Enter and Space work, announced as a button; the div needs tabindex, key handling and a role to match.

</details>

**Q3. What is the first rule of ARIA?**

<details><summary>Answer</summary>

Do not use ARIA when a native element provides the semantics and behaviour.

</details>

**Q4. How does a screen reader know what an input is?**

<details><summary>Answer</summary>

Its accessible name: aria-labelledby, aria-label, an associated label, then weaker fallbacks.

</details>

**Q5. What is the WCAG AA contrast requirement?**

<details><summary>Answer</summary>

4.5:1 for normal text, 3:1 for large text and for UI components.

</details>

**Q6. alt="" versus no alt?**

<details><summary>Answer</summary>

alt="" marks a decorative image to skip; a missing alt is an error and readers may announce the file name.

</details>

**Q7. What does tabindex="-1" do?**

<details><summary>Answer</summary>

Makes an element focusable by script but removes it from the Tab sequence.

</details>

**Q8. How do you prevent XSS when showing user text?**

<details><summary>Answer</summary>

Escape it, or use textContent or framework bindings; never put user text into innerHTML.

</details>

## 17. What to practise next
> **In one line:** solve the Day 2 set, then CSS layout.
>
> **Picture:** the next room of the house.

Practice set: [Day 2 practice problems](day-02-practice-problems.md). Previous: [Day 1](day-01-how-the-browser-works.md). Next: [Day 3: CSS layout](day-03-css-layout.md). Track index: [INDEX](INDEX.md).
