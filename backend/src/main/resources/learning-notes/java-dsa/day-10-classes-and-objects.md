# Day 10: Classes and Objects

## 1. Simple explanation
> **In one line:** a class is a blueprint, and an object is one real thing built from it, with its own values.
>
> **Picture:** a cookie cutter (the class) and the cookies (the objects): one shape, many cookies, each with its own icing.

A **class** is a blueprint (a plan). An **object** is a real thing built from that blueprint. One blueprint can produce many objects, each with its own values.

**Child-level picture:** a cookie cutter is the class. Each cookie you cut is an object. All cookies have the same shape (same fields and abilities), but one can have chocolate chips and another sprinkles (different values). Making a cookie = `new`.

```java
public class Car {                        // the blueprint
    String color;                         // field: what every car HAS
    int speed;  // field: every car has its own speed
    void drive() {                        // method: what every car can DO
        System.out.println(color + " car driving at " + speed);  // uses this car's own values
    }
    public static void main(String[] args) {  // the program starts here
        Car c1 = new Car();               // build object 1 from the blueprint
        c1.color = "red";                 // give it its own values
        c1.speed = 60;  // only c1's speed changes
        Car c2 = new Car();               // object 2, completely separate
        c2.color = "blue";  // c2 gets its own colour
        c2.speed = 90;  // and its own speed
        c1.drive();                       // red car driving at 60
        c2.drive();                       // blue car driving at 90
    }
}
```

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Class** | Blueprint describing state (fields) and behaviour (methods) |
| **Object / instance** | A concrete thing created from a class with `new` |
| **Field / instance variable** | A variable that belongs to each object (its state) |
| **Method** | Behaviour: what the object can do |
| **Constructor** | Special method that runs when an object is created, to set it up |
| **`new`** | Keyword that allocates memory for an object on the heap and calls the constructor |
| **Reference** | Variable holding the address of an object |
| **`this`** | Reference to the current object, "me" |
| **`static`** | Belongs to the class, shared by all objects |
| **Access modifier** | Who can see a member: `private`, default, `protected`, `public` |
| **Getter / setter** | Methods to read / change a private field safely |
| **Garbage collection** | JVM automatically frees objects no longer referenced |
| **Instance** | Another word for an object made from a class (example: `new Car()` creates an instance of `Car`) |
| **Field** | A variable that belongs to an object (or to the class, if static) (example: `private int speed;`) |
| **Heap** | The memory area where all objects live (example: `new int[1000]` goes on the heap) |
| **Defensive copy** | A private copy of a mutable object, so outsiders can't change your internals (example: `this.list = List.copyOf(list);`) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Blueprint** | A plan used to build many things of the same kind | the `Car` class |
| **State** | The values an object holds right now | `color = "red"`, `speed = 60` |
| **Constructor chaining** | One constructor calling another with `this(...)` | `this(name, 0);` |
| **Method chaining** | Calling methods one after another because each returns `this` | `q.where(...).limit(10)` |
| **Encapsulation** | Hiding fields and allowing changes only through checked methods | `private double balance;` plus `deposit()` |
| **Validation** | Checking input before you accept it | `if (amount <= 0) throw ...` |
| **Annotation** | A label for the compiler or tools, written with `@` | `@Override` |
| **Identity** | Being the very same object (checked with `==`) | `a == b` after `b = a` |
| **Accessor** | A method that reads a field; in records it has the field's name | `e1.level()` |
| **Static block** | Code that runs once when the class is first used | `static { ... }` |
| **Eligible for GC** | No live variable can reach the object any more, so the JVM may free it | after `a = null; b = null;` |
| **Pattern matching for `instanceof`** | Test the type and get a typed variable in one step | `o instanceof Point p` |

## 3. Constructors
> **In one line:** a constructor runs once when `new` creates an object, and puts the object into a valid starting state.
>
> **Picture:** the factory step that fills a new phone's settings before it leaves the box.

```java
public class Document {  // the blueprint for a document
    String name;  // field: the file name
    String status;  // field: NEW, UPLOADED, ...
    long sizeKb;  // field: size in kilobytes

    Document(String name, long sizeKb) {   // constructor: same name as class, NO return type
        this.name = name;                  // this.name = the field; name = the parameter
        this.sizeKb = sizeKb;  // field = parameter
        this.status = "NEW";               // sensible default
    }
    Document(String name) {                // overloaded constructor
        this(name, 0);                     // this(...) calls another constructor; must be the FIRST line
    }
    public static void main(String[] args) {  // the program starts here
        Document d1 = new Document("invoice.pdf", 240);  // uses the two-argument constructor
        Document d2 = new Document("draft.txt");  // uses the one-argument constructor
        System.out.println(d1.name + " " + d1.status + " " + d1.sizeKb); // invoice.pdf NEW 240
        System.out.println(d2.name + " " + d2.sizeKb);                   // draft.txt 0
    }
}
```
**Rules:**
- Name = class name; no return type (not even `void`; with `void` it becomes an ordinary method!).
- If you write **no** constructor, Java adds a hidden **default no-arg constructor**. As soon as you write any constructor, that free one disappears.
- Constructors can be overloaded; `this(...)` chains to another one (first statement only).
- Constructors are not inherited and can't be `static`, `final` or `abstract`.

## 4. `this` keyword
> **In one line:** `this` means "the object I'm inside right now"; it separates a field from a parameter of the same name.
>
> **Picture:** saying "my" in a sentence: "my name" versus "the name you just told me".

Uses of `this`:
1. Tell the field from a parameter with the same name: `this.name = name;`
2. Call another constructor: `this(name, 0);`
3. Pass the current object somewhere: `register(this);`
4. Return the current object for chaining: `return this;`
```java
public class Query {  // builds a SQL text step by step
    private final StringBuilder sql = new StringBuilder("SELECT * FROM docs");  // the text being built, one per Query object
    Query where(String cond) {            // returns this -> calls can be chained
        sql.append(" WHERE ").append(cond);  // add a condition
        return this;  // hand back the same object so the next call can chain
    }
    Query limit(int n) {  // add a row limit
        sql.append(" LIMIT ").append(n);  // add the limit text
        return this;  // the same object again
    }
    public static void main(String[] args) {  // the program starts here
        System.out.println(new Query().where("status='FAILED'").limit(10).sql); // fluent style
    }
}
```

## 5. Encapsulation preview: private fields, getters and setters
> **In one line:** keep fields `private` and let other code change them only through methods that check the rules.
>
> **Picture:** a bank counter: you don't walk into the vault, you ask the clerk, who checks your balance first.

Make fields `private` so outside code can't put the object into a bad state; expose controlled methods instead.
```java
public class BankAccount {  // a bank account that protects its balance
    private double balance;                         // hidden: nobody outside can write balance = -500
    private final String owner;                     // final field: set once in the constructor

    public BankAccount(String owner) { this.owner = owner; }  // constructor: the owner is set once

    public double getBalance() { return balance; }  // getter: read access
    public String getOwner() { return owner; }  // getter: read the owner

    public void deposit(double amount) {            // controlled change with validation
        if (amount <= 0) throw new IllegalArgumentException("amount must be positive");  // reject bad input before changing anything
        balance += amount;  // the only place where balance grows
    }
    public boolean withdraw(double amount) {  // may refuse: returns true only if it worked
        if (amount > balance) return false;         // business rule enforced in one place
        balance -= amount;  // take the money
        return true;  // it worked
    }
    public static void main(String[] args) {  // the program starts here
        BankAccount acc = new BankAccount("Vignesh");  // a new account with balance 0.0
        acc.deposit(1000);  // balance becomes 1000.0
        System.out.println(acc.withdraw(1500));     // false, rule protected the account
        System.out.println(acc.getOwner() + " " + acc.getBalance()); // Vignesh 1000.0
    }
}
```

## 6. Access modifiers
> **In one line:** `private`, package-private (no keyword), `protected` and `public` control who can see a member.
>
> **Picture:** rooms in a house: your bedroom (private), family rooms (package), rooms open to relatives (protected) and the front garden (public).

| Modifier | Same class | Same package | Subclass (other package) | Everywhere |
|---|---|---|---|---|
| `private` | ✅ | ❌ | ❌ | ❌ |
| *(default, no keyword)* "package-private" | ✅ | ✅ | ❌ | ❌ |
| `protected` | ✅ | ✅ | ✅ | ❌ |
| `public` | ✅ | ✅ | ✅ | ✅ |
Memory trick: **"Private → Package → Protected → Public"**, each one opens the door a little wider. A top-level class can only be `public` or default.

## 7. Static members: shared by all objects
> **In one line:** a static field or method belongs to the class itself, so there is one copy shared by every object.
>
> **Picture:** the one clock on a classroom wall, versus each student's own wristwatch.

```java
public class User {  // a class that counts how many users were created
    static int totalUsers = 0;              // ONE copy, shared by every User object
    static final String APP = "MACK-DMS";   // constant: static + final
    String name;                            // each User has its own name
    User(String name) {  // constructor
        this.name = name;  // field = parameter
        totalUsers++;                       // every constructor call bumps the shared counter
    }
    static int getTotal() { return totalUsers; } // static method: can't use 'this' or 'name'
    static { System.out.println("static block runs once, when the class is loaded"); }  // static block: runs once, when the class is first used
    public static void main(String[] args) {  // the program starts here
        new User("a"); new User("b"); new User("c");  // three objects; the counter becomes 3
        System.out.println(User.getTotal() + " users in " + APP); // 3 users in MACK-DMS
    }
}
```
| | static | instance |
|---|---|---|
| Belongs to | the class | each object |
| Copies | one | one per object |
| Access | `ClassName.member` | `object.member` |
| Can use `this`? | No | Yes |
| Typical use | counters, constants, utility methods (`Math.max`), factory methods | the object's own state and behaviour |

## 8. Objects in memory: stack and heap
> **In one line:** local variables live on the stack, objects live on the heap, and a variable of class type holds only the address.
>
> **Picture:** a coat-check ticket (on the stack) pointing to your coat on the rack (on the heap).

```java
public class MemoryDemo {  // a class to show references on the stack and objects on the heap
    int value;  // each object has its own value field
    public static void main(String[] args) {  // the program starts here
        MemoryDemo a = new MemoryDemo();  // object on heap; reference 'a' on the stack
        a.value = 10;  // write into the object a points to
        MemoryDemo b = a;                 // copy of the REFERENCE: both point to the same object
        b.value = 99;  // writes into the SAME object
        System.out.println(a.value);      // 99, changed through b
        MemoryDemo c = new MemoryDemo();  // separate object
        System.out.println(a == b);       // true, same object
        System.out.println(a == c);       // false, different objects
        a = null;                         // a no longer points anywhere
        b = null;                         // now nothing references the first object -> eligible for GC
        try {  // code that might throw
            System.out.println(a.value);  // using a null reference
        } catch (NullPointerException e) {  // expected exception: a is null
            System.out.println("NullPointerException: a is null"); // expected exception
        }
    }
}
```
```
STACK (per method call)      HEAP (shared)
 a ──────────┐
 b ──────────┴──> [MemoryDemo value=99]
 c ─────────────> [MemoryDemo value=0]
```
- **Stack:** local variables and references; each thread has its own; freed automatically when the method returns.
- **Heap:** all objects (and arrays); shared by all threads; cleaned by the garbage collector when an object is unreachable.

## 9. Object class methods: `toString`, `equals`, `hashCode`
> **In one line:** override `toString` for printing, and `equals` together with `hashCode` for "same value" comparisons and hash maps.
>
> **Picture:** the ID card every person carries: a name to show (`toString`), and a way to tell whether two cards belong to the same person (`equals` and `hashCode`).

Every class silently extends `java.lang.Object`, which gives it `toString()`, `equals()`, `hashCode()` and more. The defaults are rarely what you want.
```java
import java.util.HashSet;  // brings in HashSet
import java.util.Objects;  // brings in Objects.hash
import java.util.Set;  // brings in the Set type

public class Point {  // a point with value-based equality
    private final int x, y;  // set once, never changed
    Point(int x, int y) { this.x = x; this.y = y; }  // constructor stores both

    @Override  // replaces Object's toString
    public String toString() { return "Point(" + x + ", " + y + ")"; } // default prints Point@1b6d3586

    @Override  // replaces Object's equals
    public boolean equals(Object o) {                 // logical equality: same x and y
        if (this == o) return true;                   // same object
        if (!(o instanceof Point)) return false;      // null or different type
        Point p = (Point) o;  // now it is safe to treat o as a Point
        return x == p.x && y == p.y;  // equal when both coordinates are equal
    }
    @Override  // replaces Object's hashCode
    public int hashCode() { return Objects.hash(x, y); } // MUST be consistent with equals

    public static void main(String[] args) {  // the program starts here
        Point p1 = new Point(1, 2), p2 = new Point(1, 2);  // two separate objects with the same values
        System.out.println(p1);                       // Point(1, 2)
        System.out.println(p1 == p2);                 // false, two objects
        System.out.println(p1.equals(p2));            // true, same content
        Set<Point> set = new HashSet<>();  // a set keeps only one of each equal value
        set.add(p1); set.add(p2);  // the second add finds an equal Point and is ignored
        System.out.println(set.size());               // 1, because equals AND hashCode agree
    }
}
```
**The equals/hashCode contract:** if `a.equals(b)` is true, then `a.hashCode() == b.hashCode()` must also be true. Break it (override only `equals`) and `HashMap`/`HashSet` will treat equal objects as different. Unequal objects *may* share a hash code (a collision), which is allowed.

**Dry run: why `equals` without `hashCode` breaks a `HashSet`**

| Step | Action | What the set does | Result |
|---|---|---|---|
| 1 | `add(e1)` (a = 1) | hash of e1 (an identity hash, say 1234) → bucket 5 | stored |
| 2 | `add(e2)` (a = 1, so `e1.equals(e2)` is true) | hash of e2 (a different identity hash, say 9876) → bucket 12 | bucket 12 is empty, so `equals` is never called |
| 3 | `size()` | | **2**: a duplicate got in |
| fix | override `hashCode` as `Integer.hashCode(a)` | both go to the same bucket, and `equals` finds the match | size 1 |

## 10. Records (Java 16+): data classes in one line
> **In one line:** a `record` writes the constructor, accessors, `equals`, `hashCode` and `toString` for a plain data class.
>
> **Picture:** a pre-printed form: you only list the fields, and the rest of the paperwork is done for you.

```java
public class RecordDemo {  // shows a record
    record LogEntry(String level, String message, long timestamp) {} // fields, constructor, getters, equals, hashCode, toString: all generated
    public static void main(String[] args) {  // the program starts here
        LogEntry e1 = new LogEntry("ERROR", "upload failed", 1764565532L);  // a record object
        LogEntry e2 = new LogEntry("ERROR", "upload failed", 1764565532L);  // another record object with the same values
        System.out.println(e1.level());     // accessor is level(), not getLevel()
        System.out.println(e1.equals(e2));  // true: value-based equality
        System.out.println(e1);             // LogEntry[level=ERROR, message=upload failed, timestamp=1764565532]
    }
}
```
Records are immutable (fields are `private final`), can't extend another class, and are perfect for DTOs and parsed log lines.

## 11. Object creation order (good to know)
> **In one line:** static setup runs once per class, then for each `new`: field initialisers and instance blocks, and finally the constructor body.
>
> **Picture:** building a house: the land is prepared once for the whole street (static), then each house gets its foundation and walls before the owner decorates (the constructor).

When you call `new Child()`:
1. Class loading: static fields and static blocks run once (parent class first).
2. Memory allocated on the heap, fields set to defaults (0/null/false).
3. Constructor chain: `super()` runs up to `Object` first, then each class's field initializers and instance blocks, then its constructor body.
4. Reference returned to your variable.

**Dry run: `new Child()` for the first time, where `Child extends Parent` and both have static blocks, instance blocks and constructors**

| Step | What runs | When |
|---|---|---|
| 1 | `Parent` static fields and static blocks | once, when `Parent` is first used |
| 2 | `Child` static fields and static blocks | once, when `Child` is first used |
| 3 | `Parent` field initialisers and instance blocks | on every `new` |
| 4 | `Parent` constructor body | on every `new` |
| 5 | `Child` field initialisers and instance blocks | on every `new` |
| 6 | `Child` constructor body | on every `new` |

A second `new Child()` repeats only steps 3 to 6.

## 12. Immutable class recipe (asked often)
> **In one line:** final class, private final fields, no setters, and defensive copies of mutable inputs and outputs.
>
> **Picture:** a museum exhibit behind glass: anyone can look, nobody can change it.

1. Make the class `final` (no subclass can add mutability).
2. All fields `private final`.
3. No setters.
4. Set everything in the constructor; make **defensive copies** of mutable inputs (lists, arrays, `Date`).
5. Getters return copies (or unmodifiable views) of mutable fields.
Examples in the JDK: `String`, `Integer`, `LocalDate`, records.

## 13. Time and space complexity
> **In one line:** how much time and memory each classes and objects operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

- Creating an object: **O(1)** plus whatever the constructor does. Allocation in modern JVMs is very cheap (a pointer bump in the thread's local allocation buffer); the cost shows up later as GC work.
- Field access and method calls: **O(1)**.
- Each object has a header (about 12–16 bytes on a 64-bit JVM) plus its fields, rounded up to 8 bytes. A million small objects ≈ tens of MB, so in hot paths prefer primitives and arrays over millions of tiny objects.

## 14. Common mistakes
> **In one line:** the bugs people really make with classes and objects, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Forgetting `new`: `Car c; c.drive();` → compile error (not initialized), or `Car c = null; c.drive();` → NPE.
- Writing `void` on a constructor (it becomes a normal method, never called by `new`).
- Assuming the default constructor still exists after adding your own.
- Forgetting `this.` when parameter and field share a name (`name = name;` assigns the parameter to itself).
- Public fields everywhere (no validation, anyone can corrupt state).
- Overriding `equals` without `hashCode`.
- Using `static` for data that should be per object (all users end up sharing one name!).
- Thinking `b = a` copies the object.

### Every-corner checklist (run through it before you say "done")
- **Parameter shadowing:** `P(int x) { x = x; }` assigns the parameter to itself, so the field stays 0. Write `this.x = x;`.
- **A "constructor" with a return type is just a method:** `void Q() { ... }` never runs on `new Q()`. The compiler adds a default no-argument constructor only when you write **no** constructor at all.
- **Static through an object or `null`:** `obj.count` reads the static field, and even `((Cnt) null).n` works without an NPE, because static members belong to the class. Always write `ClassName.field`.
- **The equals contract:** reflexive, symmetric, transitive, consistent, and `x.equals(null)` must be `false`. Take an `Object` parameter (`equals(E other)` is an overload, not an override). Use `getClass()` checks when subclasses add fields, so that symmetry holds.
- **Always override `hashCode` with `equals`:** equal objects must have equal hash codes. Otherwise `HashSet` and `HashMap` keep duplicates or lose lookups.
- **Mutable keys:** changing a field used in `hashCode` after the object has gone into a `HashSet` makes it unfindable (`contains` is false, yet it is still inside).
- **Records are only shallowly immutable:** `record R(List<Integer> list)` still lets outsiders add to that list. Copy in the compact constructor: `list = List.copyOf(list);`.
- **`this` escaping:** starting a thread or registering a listener with `this` inside the constructor exposes a half-built object. Do it after construction.
- **Calling an overridable method from a constructor** runs the subclass version before the subclass fields are set (it sees `null` or 0). See Day 11.
- **Null object variables:** `Car c = null; c.drive();` throws an NPE. Initialise fields in the constructor, or use `Objects.requireNonNull` for required arguments.
- **Garbage collection:** an object becomes collectable when nothing reachable refers to it. Two objects that refer only to each other are still collected (Java does not count references).

- **`toString` on `null`:** `String.valueOf(obj)` and `"" + obj` print `null` safely, but `obj.toString()` throws an NPE when obj is null.
- **Constructor chaining order:** `this(...)` must be the first line, and a constructor cannot call both `this(...)` and `super(...)`.
- **Static counters count every `new`:** even objects that are thrown away at once (like `new User("a");` without a variable) bump the counter.
- **Getters that return mutable fields leak them:** `getList()` returning your own `ArrayList` lets the caller change it. Return `List.copyOf(list)` or an unmodifiable view.
- **`equals` with `getClass()` vs `instanceof`:** `instanceof` lets a subclass object equal a parent object; `getClass() != o.getClass()` does not. Pick one on purpose and keep it symmetric.

## 15. Interview questions with answers
> **In one line:** short questions an interviewer asks about classes and objects, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **Class vs object?** Class is the blueprint; object is a runtime instance on the heap.
2. **What is a constructor? Does it return anything?** Special initializer called by `new`; no return type (it implicitly produces the new object).
3. **Default constructor?** No-arg constructor the compiler adds only if you define none.
4. **`this` vs `this()`?** `this` refers to the current object; `this()` calls another constructor of the same class (first line only).
5. **Can a constructor be private? Why?** Yes: to prevent outside instantiation, for singletons, utility classes, or factory methods.
6. **Static vs instance variable?** One shared copy per class vs one copy per object.
7. **Can a static method access instance variables?** Not directly; there's no `this`. It needs an object reference.
8. **Why override `hashCode` when overriding `equals`?** Hash-based collections use `hashCode` to find the bucket, then `equals`; equal objects must land in the same bucket.
9. **Where are objects stored? References?** Objects on the heap; local references on the stack (fields that are references live inside their object on the heap).
10. **When is an object eligible for garbage collection?** When no live thread can reach it through any chain of references.
11. **What is a record?** A concise immutable data class (Java 16+) with generated constructor, accessors, `equals`, `hashCode`, `toString`.
12. **How to make a class immutable?** final class, private final fields, no setters, defensive copies in and out.
13. **What's the default `toString()` output?** `ClassName@hexHashCode`, e.g. `Point@1b6d3586`.
14. **Order of initialization?** Static (once, parent first) → instance fields/blocks → constructor body, parent before child.

15. **What happens, step by step, in `new Document("a.pdf", 240)`?** The class is loaded once (static parts run); memory for the object is taken and zeroed; field initialisers and instance blocks run; then the constructor body runs; finally the reference is returned.
16. **Can two objects with equal fields be `==`?** Only if they are the same object. `==` compares references; use `equals` for "same values".
17. **What does a record give you that a class does not, and what does it take away?** It writes the constructor, accessors, `equals`, `hashCode` and `toString` for you. It cannot extend another class, and its fields cannot be changed.
18. **Why do builders and query objects return `this`?** So calls can be chained in one readable statement. Each call changes the same object and hands it back.

## 16. Scenario-based questions
> **In one line:** real work situations where classes and objects decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **A `HashMap<Document, Status>` lookup returns `null` even though you just put an "equal" Document in. What's wrong?**
   `Document` overrides `equals` but not `hashCode` (or uses mutable fields in `hashCode` that changed after insertion). Override both consistently, preferably on immutable fields.
2. **All users in the app suddenly show the same name after a release. The `User` class has `static String name;`. Explain.**
   `static` makes one shared field for all objects; each new user overwrites it. Remove `static`.
3. **A WildFly app shows rising heap usage and eventually `OutOfMemoryError`. A heap dump shows a `static Map<String, Session> CACHE` with millions of entries. Why doesn't GC free them?**
   Static fields live as long as the class (often the whole deployment), and the map keeps every session reachable. Add eviction (size limit/TTL), remove entries on logout, or use a proper cache (Caffeine/Infinispan) with expiry.
4. **A config object is shared across threads and occasionally has half-updated values. How can class design help?**
   Make it immutable: final fields set in the constructor, no setters. To change config, build a new object and swap the reference (e.g. via `volatile` or `AtomicReference`).
5. **You parse 2 million `server.log` lines into objects with 10 String fields each and the job runs out of memory. Options?**
   Keep only the fields you need, use primitives (`long` epoch instead of String timestamps), enums for levels, process in streaming fashion (aggregate counts instead of storing every line), and intern repeated values.
6. **A colleague's class has 15 public fields and invalid states show up (negative sizes, null names). How do you fix the design?**
   Encapsulate: private fields, validate in the constructor and mutators, expose only needed getters, consider a builder for many optional fields.

## 17. Practice tasks
> **In one line:** problems to solve on your own so that classes and objects becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Create a `Student` class with name, roll number and marks; constructors (full and name-only); a method `grade()`; override `toString`.
2. Add a static counter of students created.
3. Create an immutable `Money` class (amount in paise as `long`, currency) with `add()` returning a new object.
4. Override `equals`/`hashCode` in `Student` by roll number and verify with a `HashSet`.
5. Write a `record LogLine(String time, String level, String logger, String message)` and a static method that parses one WildFly-style line into it.

## 17b. How it works inside (built-ins used in this note)
> **In one line:** constructor order, `equals`/`hashCode` contracts, records and `Objects.hash`, run and checked against the JDK.
>
> **Picture:** an X-ray of an object's life.

_Added 2 Dec 2026. "Inside" code is simplified, but the idea matches HotSpot (the JVM inside OpenJDK)._

### `new Car()`: what happens step by step
**Picture:** ordering a custom cake. (1) The bakery checks it knows the recipe (class loading). (2) It takes an empty cake box off a stack of boxes kept right next to the oven (fast allocation). (3) It wipes the box clean (zeroing). (4) It puts a label on it saying "Car cake" (the header). (5) The decorator follows the recipe (the constructor). (6) You get a ticket with the box number (the reference).

The compiler turns `Car c1 = new Car();` into this bytecode:
```
new Car             // 1-4: allocate a zeroed Car object with its header, push the reference
dup                 // copy the reference (one copy for the constructor, one to keep)
invokespecial Car.<init>()V   // 5: run the constructor on it
astore_1            // 6: store the reference in local variable c1
```
1. **Class loading (only the first time):** if `Car` isn't loaded yet, the class loader reads `Car.class`, checks the bytecode (verification), and runs static initializers (`<clinit>`). See "static" below.
2. **Allocation:** each thread owns a private chunk of the heap called a **TLAB** (Thread-Local Allocation Buffer). Allocating is just "move my pointer forward by the object's size" (**bump-the-pointer**), with no locking. That's why `new` is so cheap, often around 10 CPU instructions.
3. **Zeroing:** all fields are set to 0 / `false` / `null`. That's where field defaults come from.
4. **Header:** every object starts with a header: a **mark word** (8 bytes: identity hash, lock state, GC age) and a **class pointer** (4 bytes with compressed pointers) saying "I'm a Car". Then come the fields, and the size is rounded up to a multiple of 8 bytes.
5. **Constructor:** `<init>` first calls the parent's constructor (`super()`, all the way up to `Object`), then runs field initializers and instance blocks in the order they're written, then the constructor body.
6. **Reference:** the address-like value is stored in your variable.
- **Time:** O(1) for the allocation itself + whatever the constructor does. **Space:** header + fields, rounded up to 8 bytes.

**Size example** (64-bit JVM with compressed pointers, the default under 32 GB of heap):
```
class Car { String color; int speed; }
header: mark word 8 + class pointer 4 = 12 bytes
color (reference)                      = 4 bytes
speed (int)                            = 4 bytes
total = 20 → rounded up to 24 bytes   (plus the String object itself, separately)
```
You can measure real layouts with the JOL tool (`org.openjdk.jol`).

### Escape analysis: when an object never reaches the heap
If the JIT compiler proves an object never leaves a method (it isn't returned, stored in a field, or passed somewhere that keeps it), it can skip the heap entirely and keep the fields in CPU registers (**scalar replacement**). So "all objects live on the heap" is the **language rule**, and the JVM is allowed to cheat when nobody can notice.

### `static` fields and `static { }` blocks: class initialization
- The compiler gathers all static field initializers and static blocks, in source order, into one hidden method called `<clinit>`.
- The JVM runs `<clinit>` **exactly once**, the first time the class is actively used (first `new`, first static method call, first non-constant static field access). It holds a lock while doing it, so two threads can't both initialise the class.
- Static fields are stored with the class's data (in HotSpot, in the `java.lang.Class` object on the heap), which is why a static collection keeps its contents alive as long as the class is loaded.
- `static final` **compile-time constants** (`static final String APP = "MACK-DMS";`) are copied directly into every class that uses them, so reading them doesn't even trigger class initialization.

### Stack vs heap, and when the GC frees an object
- Each thread has its own **stack** of frames (Day 7). Local variables, including references, live in frames.
- The GC never asks "is anyone still using this?" one object at a time. It starts from **GC roots** (local variables in all live frames, static fields, active threads, JNI references) and **marks** everything it can reach by following references. Whatever isn't marked is garbage, and its space is reused.
- That's why two objects that only point at **each other** (a cycle) are still collected: no path from a root reaches them. (Reference counting, used by some other languages, would leak them.)
- Most objects die young, so the heap is split into a **young generation** (cheap, frequent collections) and an **old generation**. The G1 collector (the default) does this in regions.

### `Object.toString()`
```java
public String toString() {  // Object's default toString
    return getClass().getName() + "@" + Integer.toHexString(hashCode()); // e.g. Point@1b6d3586
}
```
O(1)-ish. The hex part is the **identity hash code**, not a memory address.

### `Object.equals(Object o)` and `Object.hashCode()`
```java
public boolean equals(Object obj) { return this == obj; }   // default: same object only
public native int hashCode();                                // default: identity hash
```
- The default **identity hash** is generated the first time it's asked for (HotSpot uses a thread-local random-number generator, not the address), then stored in the object's mark word so it never changes, even when the GC moves the object.
- Both O(1).

### `Objects.hash(x, y)` and `Objects.equals(a, b)`
```java
public static int hash(Object... values) {         // varargs → a new Object[] and boxing of x and y!
    return Arrays.hashCode(values);  // start with 1, then 31 * result + each hash
}
public static int hashCode(Object[] a) {           // Arrays.hashCode
    if (a == null) return 0;  // a null array hashes to 0
    int result = 1;                                // start at 1
    for (Object e : a)  // for each value
        result = 31 * result + (e == null ? 0 : e.hashCode()); // same 31 recipe as String
    return result;  // the combined hash
}
public static boolean equals(Object a, Object b) {  // null-safe equality
    return (a == b) || (a != null && a.equals(b)); // null-safe: no NPE if a is null
}
```
- `Objects.hash(1, 2)` = 31 × (31 × 1 + 1) + 2 = **994**.
- O(k) for k fields. Because of varargs and boxing it **allocates** on every call. In very hot code (millions of `HashMap` lookups), write it by hand: `return 31 * x + y;`.

### `instanceof` and the cast `(Point) o`
The JVM reads the object's class pointer from its header and checks whether that class is `Point` or a subclass of it. HotSpot caches a short list of each class's parents, so this is O(1) in practice. `null instanceof Point` is always `false`, which is why `equals` doesn't need a separate null check.

### Records: what the compiler writes for you
For `record LogEntry(String level, String message, long timestamp) {}` you get:
```java
final class LogEntry extends java.lang.Record {             // final, and extends Record (so it can't extend anything else)
    private final String level;                             // one private final field per component
    private final String message;  // one private final field per component
    private final long timestamp;  // one private final field per component
    LogEntry(String level, String message, long timestamp) { // the "canonical" constructor
        this.level = level; this.message = message; this.timestamp = timestamp;  // store every component
    }
    public String level() { return level; }                 // accessors named after the components
    public String message() { return message; }  // accessor for message
    public long timestamp() { return timestamp; }  // accessor for timestamp
    // equals, hashCode, toString: generated at runtime through invokedynamic (ObjectMethods.bootstrap)
}
```
`equals` compares every component, `hashCode` combines them (31-style), and `toString` prints `LogEntry[level=ERROR, ...]`. Each is O(number of components). Note: a record holding an array or a `List` is only **shallowly** immutable: the list itself can still be changed unless you copy it in the constructor (`List.copyOf`).

### `HashSet.add(p)` (preview of Day 16)
`HashSet` is a `HashMap` in disguise: `add(p)` calls `map.put(p, PRESENT)`. `put` computes `p.hashCode()`, picks a bucket, and checks the items already in that bucket with `equals`. That's why the demo's set has size 1 only when **both** methods are overridden. Full internals in Day 16.

### Run it yourself: `Day10Inside.java`
One program that shows the real order of object creation, the equals/hashCode contract breaking in two different ways, what a record writes for you, and a simple `Objects.hash` checked against the JDK on 100,000 random inputs.

**New words:** **class initialization** is the one-time setup when a class is first used (its `static` fields and `static { }` blocks run then). A **bucket** is one slot of a HashSet's internal table, chosen from the hash code. A **contract** is a rule other code relies on; here it is "equal objects must have equal hash codes".
```java
import java.util.*;                                         // HashSet, Objects, Arrays, Random

public class Day10Inside {                                  // what happens inside new, equals/hashCode, records
    static StringBuilder log = new StringBuilder();         // records the order things happen in

    static class Car {                                      // a class with every kind of initializer
        static int made;                                    // one shared counter for ALL cars
        static { log.append("static-block "); }             // runs ONCE, when the class is first used
        String name = initName();                           // field initializer: runs for every new Car
        { log.append("instance-block "); }                  // instance block: runs before the constructor body
        Car() { made++; log.append("constructor "); }       // the constructor body runs last
        String initName() { log.append("field "); return "car"; } // helper that logs
    }

    static class BadPoint {                                 // overrides equals but FORGETS hashCode
        final int x, y;                                     // coordinates
        BadPoint(int x, int y) { this.x = x; this.y = y; }  // store them
        @Override public boolean equals(Object o) {         // equal when coordinates match
            return o instanceof BadPoint p && p.x == x && p.y == y; // pattern match + compare
        }
    }

    static class MutablePoint {                             // equals and hashCode, but the fields can change
        int x, y;                                           // NOT final
        MutablePoint(int x, int y) { this.x = x; this.y = y; } // store them
        @Override public boolean equals(Object o) { return o instanceof MutablePoint p && p.x == x && p.y == y; }  // equal when the coordinates are equal (uses pattern matching for instanceof)
        @Override public int hashCode() { return Objects.hash(x, y); } // depends on x and y
    }

    record Point(int x, int y) {}                           // the compiler writes equals, hashCode, toString

    static int myHash(Object... values) {                   // what Objects.hash does (same as Arrays.hashCode)
        int h = 1;                                          // start at 1
        for (Object v : values) h = 31 * h + (v == null ? 0 : v.hashCode()); // mix each value in
        return h;                                           // the combined hash
    }

    public static void main(String[] args) {  // the program starts here
        log.append("main-starts ");                         // before the first use of Car
        new Car();                                          // first car: class loads, then the object is built
        new Car();                                          // second car: the static block does NOT run again
        System.out.println(log.toString().trim());          // the order
        System.out.println("cars made: " + Car.made);       // 2

        Set<BadPoint> bad = new HashSet<>();                // HashSet uses hashCode FIRST, then equals
        bad.add(new BadPoint(1, 2)); bad.add(new BadPoint(1, 2)); // "equal" points, different default hashes
        System.out.println("BadPoint set size: " + bad.size()); // almost always 2: the duplicate slipped in

        Set<MutablePoint> set = new HashSet<>();            // a set of mutable keys
        MutablePoint m = new MutablePoint(1, 2);            // the key
        set.add(m);                                         // stored in the bucket for hash(1, 2)
        m.x = 5;                                            // changed AFTER being stored
        System.out.println("contains after change: " + set.contains(m) + ", size " + set.size()); // false, 1: lost

        Point p = new Point(3, 4), q = new Point(3, 4);     // two record objects
        System.out.println(p + " " + p.equals(q) + " " + (p == q) + " " + (p.hashCode() == q.hashCode())); // Point[x=3, y=4] true false true

        Random rnd = new Random(10);                        // fixed seed
        int mismatches = 0;                                 // disagreements with the JDK
        for (int t = 0; t < 100_000; t++) {                 // random pairs and triples
            Integer a = rnd.nextInt(), b = rnd.nextBoolean() ? null : rnd.nextInt(); // sometimes null
            String c = "s" + rnd.nextInt(100);              // a string value
            if (myHash(a, b, c) != Objects.hash(a, b, c)) mismatches++; // must match
        }
        System.out.println("mismatches: " + mismatches);    // expect 0
        System.out.println(new Object().toString().startsWith("java.lang.Object@")); // default toString = class@hexHash
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
main-starts static-block field instance-block constructor field instance-block constructor
cars made: 2
BadPoint set size: 2
contains after change: false, size 1
Point[x=3, y=4] true false true
mismatches: 0
true
```
**What the output teaches:**
- Order: the class is set up once (`static-block`) when it's **first used**, not at program start (`main-starts` comes first). Then, for **every** object: field initializers and instance blocks (top to bottom), then the constructor body.
- `BadPoint` overrides `equals` but not `hashCode`, so two equal points get different default hashes, land in different buckets, and the set keeps both: **size 2**. Rule: override both or neither.
- `MutablePoint` was changed after being added. The set still looks in the bucket for the **new** hash, so `contains` is false even though the object is inside (size 1). Keys in a HashSet or HashMap must not change; records and `final` fields make that easy.
- A record gets `equals`, `hashCode` and a readable `toString` for free: two records with the same values are `equals` (but still different objects, so `==` is false).
- `Objects.hash(a, b, c)` is `31 * (31 * (31 * 1 + h(a)) + h(b)) + h(c)`, with `null` counting as 0.

## 17c. Corrections and precision notes
> **In one line:** corrections and exact facts about classes and objects.
>
> **Picture:** a red-pen correction in the margin.

- **Section 5, `BankAccount` uses `double balance`.** That's fine for showing encapsulation, but it breaks the Day 2 money rule (`0.1 + 0.2` is not exactly `0.3`). Real code keeps money as a `long` count of paise, or as `BigDecimal`:
```java
private long balancePaise;                          // 1000 rupees = 100000 paise, exact
public void deposit(long paise) {                   // amounts in paise: whole numbers only
    if (paise <= 0) throw new IllegalArgumentException("amount must be positive"); // guard
    balancePaise = Math.addExact(balancePaise, paise); // exact add, throws on overflow
}
```
- **Section 8, "objects on the heap":** the language rule is right, but the JIT may avoid heap allocation for objects that never escape a method (see 17b, escape analysis). Say "conceptually on the heap" if an interviewer digs in.
- **Section 9, `Point@1b6d3586`:** the hex number is the **identity hash code**, not the memory address. Objects move during GC, but their identity hash stays the same.
- **Section 13, header size:** with compressed class pointers (the default) the header is **12 bytes**; without them it's 16. An object with no fields still takes 16 bytes because of 8-byte alignment.

## 17d. More scenario-based questions
> **In one line:** real work situations where classes and objects decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A `Document` class uses `Objects.hash(id, name, version)` in `hashCode()`, and a profiler shows it as a hotspot in a job that does 50 million `HashMap` lookups. Why, and what do you do?**
   `Objects.hash` is varargs: every call creates an `Object[]` and boxes `version` (if it's a primitive). Write the formula by hand (`int h = id.hashCode(); h = 31 * h + name.hashCode(); h = 31 * h + version; return h;`) or cache the hash in a field if the object is immutable.
8. **After a deploy, the first request to the app takes 3 seconds and later ones take 20 ms. The slow part is a class with a big `static { }` block that loads country codes. Explain and suggest a fix.**
   The static block runs once, during class initialization, on the first use, so the first request pays for it. Warm it up at startup (call it in a startup bean), or load lazily only what's needed. Also make sure an exception there doesn't happen: it would cause `ExceptionInInitializerError`, and the class would be unusable until restart (`NoClassDefFoundError` afterwards).
9. **Two parent and child objects point at each other (`parent.child = c; c.parent = p;`). A teammate says this leaks memory because "they keep each other alive". Are they right?**
   No. Java's GC traces from GC roots; if nothing reachable points at either object, both are collected, cycle or not. A real leak needs a path from a root (often a static collection or a long-lived cache).
10. **A `record Config(List<String> hosts)` is shared between threads, and a host list "changes by itself". The record is immutable, isn't it?**
   Only shallowly: the field can't be re-pointed, but the `List` it holds can still be modified by whoever has that list. Copy it in a compact constructor: `record Config(List<String> hosts) { Config { hosts = List.copyOf(hosts); } }`.

**Practice:** solve [day-10-practice-problems.md](day-10-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 17e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** five small programs inside one that print the real order of object creation, copying, hashing and printing.
>
> **Picture:** a slow-motion replay of a cricket shot: you see every movement that was too fast to notice live.

The program prints a line at every step, so you can see the real order of events.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | The first `new Doc(...)` | Static block (once) → field initialiser → instance block → constructor body |
| 2 | A constructor that chains with `this(name, 0)` | The chained constructor's body runs first, then the short one's body; no static block this time |
| 3 | Copying a reference | Three names, one object: a change through `b` shows through `d1` |
| 4 | `equals` without `hashCode` | Two "equal" objects both stay in a `HashSet`; the record version keeps one |
| 5 | Printing objects and `null` | `+` and `String.valueOf` print `null`; calling `.toString()` on null throws |

```java
import java.util.*;                                             // HashSet, Objects

public class Day10Trace {                                       // prints the order in which object-related things really happen
    static class Doc {                                          // a class that announces every step of its creation
        static int created;                                     // shared counter
        static { System.out.println("  [static block] Doc class loaded, created = " + created); } // runs once
        String name = initName();                               // a field initialiser that prints
        long sizeKb;                                            // starts at 0
        { System.out.println("  [instance block] name so far = " + name + ", sizeKb = " + sizeKb); } // runs before the constructor body
        Doc(String name, long sizeKb) {                         // the main constructor
            System.out.println("  [constructor(name, size)] body starts"); // after fields and blocks
            this.name = name; this.sizeKb = sizeKb;             // set the fields
            created++;                                          // count it
        }
        Doc(String name) {                                      // the short constructor
            this(name, 0);                                      // chain to the main one first
            System.out.println("  [constructor(name)] body runs after the chained one"); // then this body
        }
        static String initName() { System.out.println("  [field init] name = \"untitled\""); return "untitled"; } // shows when it runs
    }
    static class NoHash {                                       // equals without hashCode: a bug on purpose
        final int x;                                            // the value
        NoHash(int x) { this.x = x; }                           // store it
        @Override public boolean equals(Object o) { return o instanceof NoHash n && n.x == x; } // equal values
    }
    record Pt(int x, int y) {}                                  // a record: equals and hashCode are generated

    public static void main(String[] args) {                    // run every trace
        System.out.println("Trace 1: first new Doc(\"a.pdf\", 240)"); // heading
        Doc d1 = new Doc("a.pdf", 240);                         // watch the order
        System.out.println("  result: " + d1.name + " " + d1.sizeKb + ", created = " + Doc.created); // final state
        System.out.println("Trace 2: new Doc(\"b.txt\") chains with this(name, 0)"); // heading
        Doc d2 = new Doc("b.txt");                              // no static block this time
        System.out.println("  result: " + d2.name + " " + d2.sizeKb + ", created = " + Doc.created); // final state
        System.out.println("Trace 3: copying a reference, not an object"); // heading
        Doc a = d1, b = a;                                      // three names, one object
        b.sizeKb = 999;                                         // change through b
        System.out.println("  d1.sizeKb = " + d1.sizeKb + ", a == d1: " + (a == d1) + ", d1 == d2: " + (d1 == d2)); // same object or not
        System.out.println("Trace 4: HashSet with and without hashCode"); // heading
        Set<NoHash> bad = new HashSet<>();                      // a set of the buggy class
        bad.add(new NoHash(1)); bad.add(new NoHash(1));         // two equal values
        System.out.println("  equals is true: " + new NoHash(1).equals(new NoHash(1)) + ", but the set size is " + bad.size() + " (their identity hash codes differ, and HashSet compares hash codes before it calls equals)"); // the bug
        Set<Pt> good = new HashSet<>();                         // a set of records
        good.add(new Pt(1, 2)); good.add(new Pt(1, 2));         // two equal values
        System.out.println("  record set size = " + good.size() + ", hashCode equal: " + (new Pt(1, 2).hashCode() == new Pt(1, 2).hashCode())); // correct
        System.out.println("Trace 5: printing objects");        // heading
        Object nothing = null;                                  // a null reference
        System.out.println("  record: " + new Pt(3, 4) + ", null with +: " + nothing + ", String.valueOf(null object): " + String.valueOf(nothing)); // safe ways
        try { nothing.toString(); } catch (NullPointerException e) { System.out.println("  nothing.toString() -> NullPointerException"); } // the unsafe way
    }
}
```
```text
Trace 1: first new Doc("a.pdf", 240)
  [static block] Doc class loaded, created = 0
  [field init] name = "untitled"
  [instance block] name so far = untitled, sizeKb = 0
  [constructor(name, size)] body starts
  result: a.pdf 240, created = 1
Trace 2: new Doc("b.txt") chains with this(name, 0)
  [field init] name = "untitled"
  [instance block] name so far = untitled, sizeKb = 0
  [constructor(name, size)] body starts
  [constructor(name)] body runs after the chained one
  result: b.txt 0, created = 2
Trace 3: copying a reference, not an object
  d1.sizeKb = 999, a == d1: true, d1 == d2: false
Trace 4: HashSet with and without hashCode
  equals is true: true, but the set size is 2 (their identity hash codes differ, and HashSet compares hash codes before it calls equals)
  record set size = 1, hashCode equal: true
Trace 5: printing objects
  record: Pt[x=3, y=4], null with +: null, String.valueOf(null object): null
  nothing.toString() -> NullPointerException
```
**What to notice:**
- In Trace 1, `name` was `"untitled"` and `sizeKb` was 0 inside the instance block. The constructor body sets the real values last.
- In Trace 2, the static block did not run again: it runs once per class, not once per object.
- In Trace 4, the record got `equals` and `hashCode` right for free. With a normal class you must write both.

## 17f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** each Object and Objects helper from this note as a few lines of plain Java, with its cost, checked against the real one.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `new ClassName(...)` | makes an object and runs the constructor | take zeroed memory, run field initialisers and blocks, run the constructor body | O(fields) | O(object size) |
| `Object.toString()` (default) | `ClassName@hex` | `getClass().getName() + "@" + Integer.toHexString(hashCode())` | O(1) | O(1) |
| `Object.equals(o)` (default) | same object? | `this == o` | O(1) | O(1) |
| `Object.hashCode()` (default) | an identity number, fixed once asked | a random number stored in the object header | O(1) | O(1) |
| `Objects.hash(a, b, ...)` | one hash for several values | `result = 1; result = 31 * result + hash(each)` | O(number of values) | O(values): a varargs array plus boxing |
| `Objects.equals(a, b)` | null-safe equality | `a == b`, or else `a != null && a.equals(b)` | cost of `a.equals(b)` | O(1) |
| `Objects.requireNonNull(x, msg)` | fail early on null | `if (x == null) throw new NullPointerException(msg);` | O(1) | O(1) |
| `Integer.toHexString(v)` | v in base 16 (as unsigned bits) | take 4 bits at a time with `& 15` and `>>> 4` | O(8) | O(1) |
| record `equals` / `hashCode` / `toString` | value-based versions, written for you | compare every component; combine their hashes; `Name[a=1, b=2]` | O(components) | O(1) |
| `o instanceof Point p` | type test plus a typed variable | `if (o instanceof Point) { Point p = (Point) o; ... }` | O(1) | O(1) |

The program writes the simple versions and compares them with the JDK on 50,000 random inputs, including `null` values.

```java
import java.util.*;                                             // Objects, Arrays, Random

public class Day10Builtins {                                    // hand-made versions of the Object helpers in this note, checked against the JDK
    record LogEntry(String level, String message, long ts) {}   // a record to compare with hand-written equals and hashCode
    static int myHash(Object... values) {                       // Objects.hash = Arrays.hashCode of the values
        if (values == null) return 0;                           // null array
        int result = 1;                                         // start at 1
        for (Object e : values) result = 31 * result + (e == null ? 0 : e.hashCode()); // the 31 recipe
        return result;                                          // combined hash
    }
    static boolean myEquals(Object a, Object b) { return a == b || (a != null && a.equals(b)); } // Objects.equals, null-safe
    static String myHex(int v) {                                // Integer.toHexString: the bits as base 16, no sign
        if (v == 0) return "0";                                 // special case
        String digits = "0123456789abcdef";                     // the 16 digits
        StringBuilder sb = new StringBuilder();                 // collected backwards
        while (v != 0) { sb.append(digits.charAt(v & 15)); v >>>= 4; } // last 4 bits, then shift without the sign
        return sb.reverse().toString();                         // right order
    }
    static <T> T myRequireNonNull(T x, String msg) {            // Objects.requireNonNull
        if (x == null) throw new NullPointerException(msg);     // fail early with a clear message
        return x;                                               // otherwise hand it back
    }
    static String myToString(Object o) {                        // Object.toString's default format
        return o.getClass().getName() + "@" + myHex(o.hashCode()); // class name, @, hash in hex
    }
    public static void main(String[] args) {                    // compare each hand version with the JDK one
        Random r = new Random(10);                              // fixed seed
        int bad = 0;                                            // mismatches
        for (int t = 0; t < 50000; t++) {                       // many random values
            int x = r.nextInt(), y = r.nextInt();               // two ints
            String s = r.nextBoolean() ? null : Integer.toString(r.nextInt(100)); // maybe null
            if (Objects.hash(x, y, s) != myHash(x, y, s)) bad++; // compare Objects.hash (boxing happens in both)
            if (!Integer.toHexString(x).equals(myHex(x))) bad++; // compare toHexString, negatives too
            String u = r.nextBoolean() ? null : Integer.toString(r.nextInt(3)); // maybe null
            if (Objects.equals(s, u) != myEquals(s, u)) bad++;  // compare Objects.equals
            LogEntry e1 = new LogEntry(s, u, x), e2 = new LogEntry(s, u, x); // two equal records
            if (!e1.equals(e2) || e1.hashCode() != e2.hashCode()) bad++; // records: equal values give equal hashes
        }
        Object plain = new Object();                            // an ordinary object
        if (!plain.toString().equals(myToString(plain))) bad++; // default toString format
        System.out.println("random checks: 50000 rounds, mismatches = " + bad); // expect 0
        System.out.println("Objects.hash(1, 2) = " + Objects.hash(1, 2) + " = 31 * (31 * 1 + 1) + 2"); // 994
        System.out.println("Integer.toHexString(-1) = " + Integer.toHexString(-1) + " (all 32 bits are 1)"); // ffffffff
        System.out.println("Objects.equals(null, null) = " + Objects.equals(null, null)); // true
        try { myRequireNonNull(null, "owner must not be null"); } catch (NullPointerException e) { System.out.println("requireNonNull message: " + e.getMessage()); } // clear error
        Object o = new Object();                                // identity hash is fixed once asked
        System.out.println("identity hash stays the same: " + (o.hashCode() == o.hashCode() && System.identityHashCode(o) == o.hashCode())); // true
    }
}
```
```text
random checks: 50000 rounds, mismatches = 0
Objects.hash(1, 2) = 994 = 31 * (31 * 1 + 1) + 2
Integer.toHexString(-1) = ffffffff (all 32 bits are 1)
Objects.equals(null, null) = true
requireNonNull message: owner must not be null
identity hash stays the same: true
```
**What to notice:**
- Zero mismatches: `Objects.hash` really is the 31 recipe starting from 1, and `Objects.equals` really is the null-safe one-liner.
- `Objects.hash(1, 2)` is 994. You can compute it by hand: 31 × (31 × 1 + 1) + 2.
- Negative numbers print as 8 hex digits (`-1` is `ffffffff`), because `toHexString` shows the raw bits.
- `requireNonNull` with a message makes the error say exactly which argument was missing.
- `Objects.hash` builds an array and boxes the ints on every call. In very hot code, write `31 * Integer.hashCode(x) + Integer.hashCode(y)` by hand.

## 18. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- Class = blueprint; object = instance made with `new` (heap); reference = address (stack/fields).
- Constructor: class name, no return type; default one only if you write none; `this(...)` chaining.
- `this` = current object. `static` = shared class-level; can't use `this`.
- Access: private < default (package) < protected < public.
- Override `toString`, and `equals` + `hashCode` together.
- Objects become GC-eligible when unreachable; static references keep them alive.
- Records = immutable data classes. Immutable recipe: final class, private final fields, no setters, defensive copies.

**Next:** The four pillars of OOP: encapsulation, inheritance, polymorphism and abstraction.
