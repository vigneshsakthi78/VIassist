# Day 11: The Four Pillars of OOP

## 1. Simple explanation
> **In one line:** the four pillars (encapsulation, inheritance, polymorphism and abstraction) are four ways to organise code around objects.
>
> **Picture:** a car: its engine is hidden under the bonnet (encapsulation), a sports car is a kind of car (inheritance), every car responds to "brake" in its own way (polymorphism), and you only see the pedals, not the hydraulics (abstraction).

**Object-Oriented Programming (OOP)** organizes code around objects that bundle data and behaviour. Four ideas, the "pillars", hold it up:

| Pillar | One-line meaning | Child-level picture |
|---|---|---|
| **Encapsulation** | Hide the insides, expose safe buttons | A TV remote: you press buttons, you don't touch the circuit board |
| **Inheritance** | A child class reuses and extends a parent class | A child inherits eye colour from parents, and also learns new skills |
| **Polymorphism** | One name, many forms; the right behaviour is chosen for each object | "Speak!" makes a dog bark and a cat meow |
| **Abstraction** | Show *what* something does, hide *how* | Driving a car with a steering wheel and pedals, without knowing the engine |

Memory trick: **"A PIE"** → **A**bstraction, **P**olymorphism, **I**nheritance, **E**ncapsulation.

## 2. Key definitions
> **In one line:** the words used in this note, each explained in plain English with a tiny example.
>
> **Picture:** a dictionary page for today: look a word up here the first time you meet it.

| Term | Plain meaning |
|------|---------------|
| **Superclass / parent / base** | The class being inherited from |
| **Subclass / child / derived** | The class that inherits (`extends`) |
| **`extends`** | Inherit from a class |
| **`implements`** | Promise to provide the methods of an interface |
| **`super`** | Reference to the parent part of the current object |
| **Overriding** | Child gives its own version of a parent method (same signature) |
| **Overloading** | Same name, different parameters (Day 7) |
| **Abstract class** | A partly-built class that can't be instantiated; may have abstract (bodiless) methods |
| **Interface** | A pure contract of methods a class promises to implement |
| **Upcasting** | Treating a child object as its parent type (automatic) |
| **Downcasting** | Treating a parent reference as a child type (explicit cast, can fail) |
| **Dynamic dispatch** | JVM picks the overridden method by the object's *actual* type at runtime |
| **IS-A / HAS-A** | Inheritance ("a Dog IS-A Animal") vs composition ("a Car HAS-A Engine") |
| **Override** | A subclass replaces an inherited method with the same signature; chosen at run time (example: `@Override void speak()`) |
| **Upcast / downcast** | Treating a Dog as an Animal (always safe) / an Animal as a Dog (needs a check) (example: `(Dog) animal` can throw `ClassCastException`) |

### More words used in this note
| Word | Plain meaning | Tiny example |
|---|---|---|
| **Pillar** | One of the four main ideas of OOP | encapsulation, inheritance, polymorphism, abstraction |
| **Concrete class** | A class you can actually create objects from | `PdfProcessor` (not abstract) |
| **Contract** | A promise of which methods exist, without saying how they work | `interface Storage { void save(...); }` |
| **Template method** | A fixed list of steps in the parent, where some steps are filled in by children | `process()` calls `validate`, `parse`, then counts |
| **Delegate** | Pass the work on to another object you hold | `engine.start()` inside `Car.drive()` |
| **Dependency injection** | Handing an object the parts it needs, instead of it making them itself | `new Car(new PetrolEngine())` |
| **`protected`** | Visible to subclasses and to classes in the same package | `protected String name;` |
| **Lambda** | A short way to write a one-method object | `() -> System.out.println("hi")` |
| **Functional interface** | An interface with exactly one abstract method, so a lambda can stand in for it | `Runnable`, `Comparator` |
| **Hiding** | A child field or static method with the same name as the parent's; chosen by the reference type, not the object | `p.name` gives `"parent"` |
| **`sealed`** | A class or interface that lists exactly which classes may extend it | `sealed interface Shape permits Circle, Square {}` |
| **vtable** | The JVM's table of method addresses for each class, used for fast overriding | one row per overridable method |

## 3. Encapsulation
> **In one line:** hide the data and allow changes only through methods that enforce the rules.
>
> **Picture:** a medicine bottle with a child-proof cap: you can get the pills out, but only the safe way.

Bundle data and methods together, keep the data `private`, and allow access only through methods that enforce rules.
```java
public class Encapsulation {  // shows encapsulation
    static class Temperature {  // a temperature that refuses impossible values
        private double celsius;                          // hidden state
        public double getCelsius() { return celsius; }  // getter: read the hidden value
        public void setCelsius(double c) {  // setter: change it only through this check
            if (c < -273.15) throw new IllegalArgumentException("below absolute zero"); // guard the rule
            this.celsius = c;  // the value passed the check
        }
        public double getFahrenheit() { return celsius * 9 / 5 + 32; } // derived value, no extra field
    }
    public static void main(String[] args) {  // the program starts here
        Temperature t = new Temperature();  // a new temperature (0.0 at first)
        t.setCelsius(37);  // allowed
        System.out.println(t.getFahrenheit());           // 98.6
        try {  // code that might throw
            t.setCelsius(-500);  // not allowed: below absolute zero
        } catch (IllegalArgumentException e) {  // expected exception from the setter
            System.out.println("Rejected: " + e.getMessage()); // expected exception
        }
    }
}
```
**Benefits:** data integrity (validation in one place), freedom to change internals without breaking callers, easier debugging, thread-safety control.

## 4. Inheritance
> **In one line:** `class B extends A` gives B everything A has, and B can add to it or override parts of it (IS-A).
>
> **Picture:** a child inheriting a family recipe book, then adding and changing a few recipes.

```java
public class InheritanceDemo {  // shows inheritance
    static class Employee {                               // parent
        protected String name;  // visible to subclasses
        protected double baseSalary;  // visible to subclasses
        Employee(String name, double baseSalary) {  // parent constructor
            this.name = name;  // field = parameter
            this.baseSalary = baseSalary;  // field = parameter
        }
        double salary() { return baseSalary; }  // the normal salary
        String describe() { return name + " earns " + salary(); }  // calls salary(): the object's own version runs
    }
    static class Manager extends Employee {               // child: IS-A Employee
        private double bonus;  // only managers have a bonus
        Manager(String name, double baseSalary, double bonus) {  // child constructor
            super(name, baseSalary);                      // call the parent constructor FIRST
            this.bonus = bonus;  // the child's own field
        }
        @Override  // replaces the parent's salary()
        double salary() { return super.salary() + bonus; } // reuse parent logic, then extend it
    }
    public static void main(String[] args) {  // the program starts here
        Employee e = new Employee("Asha", 50000);  // a plain employee
        Manager m = new Manager("Vignesh", 70000, 20000);  // a manager: base 70000 plus bonus 20000
        System.out.println(e.describe());                 // Asha earns 50000.0
        System.out.println(m.describe());                 // Vignesh earns 90000.0 (describe uses the overridden salary)
    }
}
```
**Types of inheritance:**
- Single (B extends A), multilevel (C extends B extends A), hierarchical (B and C both extend A): ✅ with classes.
- **Multiple inheritance of classes** (C extends A, B): ❌ not allowed, because of the **diamond problem** (if A and B both define `run()`, which does C get?).
- Multiple inheritance of **interfaces**: ✅ `class C implements X, Y`.

**What's inherited:** public and protected members (and package-private ones within the same package). **Not inherited:** private members (they exist in the object but the child can't touch them directly), constructors, static members aren't overridden (they're hidden).

**`super` uses:** `super(...)` to call the parent constructor (must be first line; if omitted, the compiler inserts `super()`), `super.method()` to call the parent's version, `super.field` to reach a hidden parent field.

## 5. Polymorphism
> **In one line:** one call, `animal.speak()`, runs the version that belongs to the object's real class, decided at run time.
>
> **Picture:** a universal remote's "power" button: the TV, the speaker and the fan each switch themselves on in their own way.

**Compile-time (static) polymorphism:** method **overloading**; the compiler picks the method from argument types.
**Runtime (dynamic) polymorphism:** method **overriding**; the JVM picks the method from the actual object type.
```java
import java.util.List;  // brings in List.of

public class PolymorphismDemo {  // shows runtime polymorphism
    static abstract class Notifier {                       // common parent type
        abstract void send(String msg);                    // every notifier must implement this
    }
    static class EmailNotifier extends Notifier {  // one kind of notifier
        @Override void send(String msg) { System.out.println("EMAIL: " + msg); }  // its own way to send
    }
    static class SmsNotifier extends Notifier {  // another kind
        @Override void send(String msg) { System.out.println("SMS: " + msg); }  // its own way to send
    }
    static class SlackNotifier extends Notifier {  // a third kind
        @Override void send(String msg) { System.out.println("SLACK: " + msg); }  // its own way to send
    }
    public static void main(String[] args) {  // the program starts here
        List<Notifier> channels = List.of(new EmailNotifier(), new SmsNotifier(), new SlackNotifier());  // three different objects behind one parent type
        for (Notifier n : channels) {          // same call...
            n.send("WildFly node 2 is down");  // ...different behaviour per object (dynamic dispatch)
        }
        Notifier ref = new SmsNotifier();      // upcasting: parent reference, child object
        ref.send("hi");                        // SMS: hi -> decided by the OBJECT, not the reference type
    }
}
```
Adding a new channel (e.g. `TeamsNotifier`) needs **no change** to the loop. That's the power of polymorphism (and the Open/Closed Principle: open for extension, closed for modification).

**Overriding rules:**
1. Same name and same parameter list.
2. Return type same or a subtype (covariant return).
3. Access can't be more restrictive (`public` parent method can't become `protected`).
4. Can't throw new or broader **checked** exceptions.
5. `static`, `final` and `private` methods can't be overridden.
6. Use `@Override`: the compiler then catches typos like `tostring()`.

**Fields are NOT polymorphic, and static methods are hidden, not overridden:**
```java
public class Hiding {  // shows hiding versus overriding
    static class Parent {  // parent class
        String name = "parent";  // a field
        static String kind() { return "static Parent"; }  // a static method
        String who() { return "Parent.who"; }  // an instance method
    }
    static class Child extends Parent {  // child class
        String name = "child";                       // hides the field, doesn't override it
        static String kind() { return "static Child"; } // hides the static method
        @Override String who() { return "Child.who"; }  // overrides the instance method
    }
    public static void main(String[] args) {  // the program starts here
        Parent p = new Child();  // parent reference, child object
        System.out.println(p.name);   // parent -> fields use the REFERENCE type
        System.out.println(p.who());  // Child.who -> instance methods use the OBJECT type
        System.out.println(Parent.kind()); // static Parent -> static methods belong to the class
    }
}
```

**Upcasting and downcasting:**
```java
Object o = "a string";                  // upcast: automatic, always safe
String s = (String) o;                  // downcast: explicit, OK because it really is a String
System.out.println(s.length());  // 8
Object n = 42;  // an Integer, seen as an Object
if (n instanceof String str) {          // check before downcasting (Java 16 pattern)
    System.out.println(str);  // only runs if n really is a String
} else {  // otherwise
    System.out.println("not a String, cast skipped");  // otherwise
}
try {  // code that might throw
    String bad = (String) n;            // wrong downcast
} catch (ClassCastException e) {  // expected exception: an Integer is not a String
    System.out.println("ClassCastException"); // expected exception
}
```

**Dry run: `A a = new B();` where B overrides `get()` and has its own field `name` and static `s()`**

| Expression | Decided by | Picks | Result |
|---|---|---|---|
| `a.get()` | the object's real class, at run time | `B.get()` | a `B` |
| `a.name` | the variable's declared type, at compile time (fields are never overridden) | `A.name` | `"A"` |
| `((B) a).name` | the declared type after the cast | `B.name` | `"B"` |
| `a.s()` (static) | the declared type, at compile time (statics are hidden, not overridden) | `A.s()` | `"A.s"` |
| `a.call()` calling the private `hi()` | private methods are never overridden | `A.hi()` | prints `A.hi` |

## 6. Abstraction
> **In one line:** abstract classes and interfaces describe *what* something does and leave *how* to the classes that implement them.
>
> **Picture:** a wall socket: every appliance just needs to fit the socket, and none of them needs to know how the power station works.

Hide implementation details, expose only the essential operations. Two tools: **abstract classes** and **interfaces**.

### Abstract class
```java
public class AbstractDemo {  // shows an abstract class with a template method
    static abstract class FileProcessor {                 // can't do: new FileProcessor()
        private int processed = 0;                        // can have state
        public final void process(String file) {          // template method: fixed steps (final: can't be changed)
            validate(file);  // step 1: check
            parse(file);                                  // the varying step is left to subclasses
            processed++;  // step 3: count it
        }
        private void validate(String file) {  // a private helper: subclasses cannot change it
            if (file == null || file.isBlank()) throw new IllegalArgumentException("no file");  // reject a missing name
        }
        protected abstract void parse(String file);       // no body: subclasses MUST implement
        int getProcessed() { return processed; }  // how many files this processor handled
    }
    static class PdfProcessor extends FileProcessor {  // one concrete processor
        @Override protected void parse(String f) { System.out.println("Parsing PDF " + f); }  // its own parse step
    }
    static class CsvProcessor extends FileProcessor {  // another concrete processor
        @Override protected void parse(String f) { System.out.println("Parsing CSV " + f); }  // its own parse step
    }
    public static void main(String[] args) {  // the program starts here
        FileProcessor p = new PdfProcessor();  // parent type, PDF object
        p.process("invoice.pdf");  // Parsing PDF invoice.pdf
        p.process("bill.pdf");  // Parsing PDF bill.pdf
        new CsvProcessor().process("rates.csv");  // Parsing CSV rates.csv (a separate object with its own count)
        System.out.println("PDFs processed: " + p.getProcessed()); // 2
    }
}
```

### Interface
```java
public class InterfaceDemo {  // shows interfaces
    interface Storage {                                  // a contract: WHAT, not HOW
        int MAX_MB = 100;                                // fields are implicitly public static final
        void save(String name, byte[] data);             // implicitly public abstract
        default boolean canStore(int sizeMb) {           // Java 8+: default method with a body
            return sizeMb <= MAX_MB;  // true when the file is small enough
        }
        static Storage local() { return new LocalDisk(); } // Java 8+: static factory method
    }
    interface Auditable { void audit(String action); }  // a second, unrelated capability

    static class LocalDisk implements Storage, Auditable { // a class can implement MANY interfaces
        public void save(String name, byte[] data) { System.out.println("disk <- " + name + " (" + data.length + " bytes)"); audit("save"); }  // save, then write an audit line
        public void audit(String action) { System.out.println("audit: " + action); }  // the audit capability
    }
    static class S3Bucket implements Storage {  // another storage, same contract
        public void save(String name, byte[] data) { System.out.println("s3 <- " + name); }  // its own save
    }
    public static void main(String[] args) {  // the program starts here
        Storage s = Storage.local();                     // code depends on the interface, not the class
        s.save("report.pdf", new byte[]{1, 2, 3});  // disk <- report.pdf (3 bytes), then audit: save
        System.out.println(s.canStore(250));             // false
        Storage cloud = new S3Bucket();                  // swap implementation without touching callers
        cloud.save("report.pdf", new byte[0]);  // s3 <- report.pdf
        Runnable task = () -> System.out.println("lambda implements a functional interface"); // one abstract method -> lambda
        task.run();  // runs the lambda
    }
}
```

### Abstract class vs interface
| | Abstract class | Interface |
|---|---|---|
| Keyword | `abstract class`, `extends` | `interface`, `implements` |
| Multiple? | A class extends only ONE | A class implements MANY |
| State (instance fields) | Yes | No (only `public static final` constants) |
| Constructors | Yes (called via `super`) | No |
| Methods | abstract + concrete, any access | abstract, `default`, `static`, `private` (Java 9+) |
| Use when | Related classes share code/state ("is a kind of") | Unrelated classes share a capability ("can do": `Comparable`, `Runnable`) |

Since Java 17 you can also use **sealed** classes/interfaces to limit which classes may extend them: `sealed interface Shape permits Circle, Square {}`.

## 7. Composition over inheritance (HAS-A)
> **In one line:** build classes out of other objects (HAS-A) instead of deep inheritance chains.
>
> **Picture:** Lego: snap ready-made pieces together instead of carving one giant block.

Inheritance is tight coupling: a change in the parent can break every child. Often it's better for a class to **contain** another object and delegate to it.
```java
public class CompositionDemo {  // shows composition
    interface Engine { String start(); }  // the part's contract
    static class PetrolEngine implements Engine { public String start() { return "vroom"; } }  // one engine
    static class ElectricEngine implements Engine { public String start() { return "hum"; } }  // another engine
    static class Car {  // a car that is built from an engine
        private final Engine engine;                       // Car HAS-A Engine
        Car(Engine engine) { this.engine = engine; }       // engine handed in (dependency injection)
        String drive() { return "Car goes " + engine.start(); } // delegate to the part
    }
    public static void main(String[] args) {  // the program starts here
        System.out.println(new Car(new PetrolEngine()).drive());   // Car goes vroom
        System.out.println(new Car(new ElectricEngine()).drive()); // Car goes hum, swapped without subclassing
    }
}
```
Rule of thumb: use inheritance only for a true, stable IS-A relationship; otherwise compose. This is exactly how frameworks like Jakarta EE/CDI on WildFly and Spring inject dependencies.

## 8. `final` keyword summary
> **In one line:** `final` freezes things: a variable can't be reassigned, a method can't be overridden, a class can't be extended.
>
> **Picture:** a sealed envelope: once closed, it can't be changed.

| On | Meaning |
|---|---|
| variable | assign once |
| method | can't be overridden |
| class | can't be extended (`String`, `Integer`) |

## 9. SOLID in one breath (bonus, common in senior interviews)
> **In one line:** five design rules that keep classes small, replaceable and easy to extend.
>
> **Picture:** the building regulations that stop a house from falling down when you add a room.

- **S**ingle Responsibility: one reason to change per class.
- **O**pen/Closed: add behaviour by adding classes, not editing old ones (polymorphism).
- **L**iskov Substitution: a subclass must work anywhere its parent is expected (a `Square` that breaks `Rectangle.setWidth` violates it).
- **I**nterface Segregation: many small interfaces beat one fat one.
- **D**ependency Inversion: depend on interfaces, not concrete classes (`Storage`, not `S3Bucket`).

## 10. Time and space complexity
> **In one line:** how much time and memory each OOP operation costs as the input grows.
>
> **Picture:** a price list: before you buy (choose an approach), check what it costs for 10, 1,000 and 1,000,000 items.

- An overridden (virtual) method call is **O(1)**: the JVM looks it up in the class's method table (vtable), and the JIT often inlines it. Interface calls are also O(1).
- Inheritance adds no per-call cost worth worrying about; a subclass object holds its own fields plus all inherited fields.

## 11. Common mistakes
> **In one line:** the bugs people really make with OOP, and the one-line fix for each.
>
> **Picture:** a list of the potholes on a road you drive every day: once you know where they are, you steer around them.

- Forgetting `super(...)` when the parent has no no-arg constructor → compile error.
- Calling an overridable method from a constructor (the child's override runs before the child's fields are initialized).
- Overloading when you meant to override (`equals(Point p)` instead of `equals(Object o)`): `@Override` would catch it.
- Expecting fields or static methods to behave polymorphically.
- Downcasting without `instanceof` → `ClassCastException`.
- Deep inheritance trees (5+ levels) for code reuse; prefer composition.
- Getters/setters for every field without thought: that's not real encapsulation.

### Every-corner checklist (run through it before you say "done")
- **What is NOT polymorphic:** fields, static methods and private methods are chosen by the declared type (or the enclosing class), never by the object. A subclass method with the same name as a private parent method is a brand-new method.
- **Override rules:** same signature. The return type may be a subclass (a covariant return: `B get()` overriding `A get()`). Access may not be narrower (`public` → package-private doesn't compile). An override may not throw **new or broader checked** exceptions, but it may throw fewer.
- **Use `@Override`:** without it, a typo (`equals(MyType o)`, `tostring()`) silently creates an overload or a new method.
- **Casting:** an upcast is automatic. A downcast checks at run time: `(B) new A()` throws `ClassCastException`. Test with `instanceof` first, or use pattern matching: `if (a instanceof B b)`.
- **Constructors and inheritance:** constructors are not inherited. The first line of every constructor is `super(...)` (added for you if missing), so a parent without a no-argument constructor forces subclasses to call `super(args)`. Calling an overridable method from a constructor runs the child's version before the child's fields are set.
- **The diamond:** a class can implement two interfaces with the same default method only if it overrides it, and it can pick one with `I.super.who()`. A class's own method beats an interface default.
- **Generics are not covariant:** a `List<Object>` variable can't hold an `ArrayList<String>` (compile error), while arrays are covariant (`Object[] arr = new Integer[1]; arr[0] = "s";` throws `ArrayStoreException`).
- **`protected`** also gives access to the whole package, not just to subclasses.
- **Liskov rule:** a subclass must work everywhere the parent works. A `Square extends Rectangle` whose `setWidth` also changes the height breaks callers. That's a sign to prefer composition.
- **`final` and `abstract` together** don't compile on a method or a class. `sealed` classes (Java 17) list exactly which classes may extend them.

- **`instanceof` with `null` is false:** `null instanceof String` is false, so the pattern `if (o instanceof String s)` also protects you from `null`.
- **`super.method()` goes up exactly one level:** in C extends B extends A, `super.f()` inside C calls B's version (which may itself call A's).
- **Interface fields are constants:** `int MAX_MB = 100;` inside an interface is `public static final`, so it cannot be changed and is shared by everyone.
- **A parent reference only sees parent methods:** with `Employee e = new Manager(...)`, `e.getBonus()` does not compile, even though the object has it. Downcast after an `instanceof` check, or move the method up.
- **Abstract methods can be called from the parent:** `process()` in the abstract class calls `parse()`, which has no body there; the child's version runs at run time.

## 12. Interview questions with answers
> **In one line:** short questions an interviewer asks about OOP, with answers you can say out loud in under a minute.
>
> **Picture:** a rehearsal before a play: practise the lines so they come out smoothly on the day.

1. **What are the four pillars of OOP?** Encapsulation, inheritance, polymorphism, abstraction.
2. **Encapsulation vs abstraction?** Encapsulation hides *data* (private fields + controlled access); abstraction hides *complexity* (exposes what, not how, via interfaces/abstract classes).
3. **Why doesn't Java support multiple inheritance of classes?** To avoid the diamond problem's ambiguity. Interfaces provide multiple inheritance of type; if two default methods clash, the class must override and choose (`X.super.method()`).
4. **Overloading vs overriding?** Overloading: same class (or subclass), different parameters, compile-time. Overriding: subclass, same signature, runtime.
5. **Can we override static methods? private? final?** No. Static methods are hidden, private aren't visible, final are locked.
6. **Can a constructor be overridden?** No, constructors aren't inherited. They can be overloaded.
7. **Abstract class vs interface, and when to use each?** See table: abstract class for shared state/code in a family; interface for a capability contract across unrelated classes and for multiple inheritance of type.
8. **Can an abstract class have a constructor?** Yes; it runs when a subclass object is created.
9. **Can an abstract class have zero abstract methods?** Yes, to prevent direct instantiation.
10. **What is dynamic method dispatch?** Runtime selection of the overridden method based on the actual object type through a parent reference.
11. **What is covariant return type?** An overriding method may return a subtype of the parent's return type.
12. **What is a functional interface?** An interface with exactly one abstract method (`Runnable`, `Comparator`); can be implemented with a lambda. `@FunctionalInterface` enforces it.
13. **Composition vs inheritance?** HAS-A vs IS-A. Composition is more flexible and loosely coupled; prefer it unless there's a genuine IS-A relationship.
14. **What is `super`?** Reference to the parent class part: call parent constructor/methods/fields.
15. **What happens if a class implements two interfaces with the same default method?** Compile error unless the class overrides it; it may call `A.super.m()` to pick one.

16. **What does `List<Notifier> channels` buy you over three separate variables?** One loop handles every channel, and adding a new channel class needs no change to the loop (open for extension, closed for modification).
17. **Why make `process()` final in the template-method example?** So no subclass can skip `validate` or forget to count. Children may change only the step that is meant to vary (`parse`).
18. **What is the cost of a virtual (overridable) method call?** One table lookup (vtable) at most, and the JIT usually removes even that by inlining when only one or two classes are seen at a call site.
19. **How do you test code that depends on an interface?** Pass a small fake implementation (for example a `Storage` that records names in a list) and check what it received. That is why depending on interfaces makes code easy to test.

## 13. Scenario-based questions
> **In one line:** real work situations where OOP decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

1. **The MACK-DMS upload flow must support PDF, TIFF and, next quarter, DOCX. Today it's a big `if (type.equals("PDF")) ... else if ...`. How do you redesign?**
   Define an interface `DocumentParser { boolean supports(String type); ParsedDoc parse(InputStream in); }` with one class per format. The flow picks the parser by type (map or list lookup) and calls `parse`. Adding DOCX = adding one class (Open/Closed, polymorphism).
2. **After someone added a method to a base class, three subclasses in other modules broke in production. What design lesson?**
   Deep inheritance is fragile (the "fragile base class" problem). Prefer composition and small interfaces; mark classes/methods `final` when not designed for extension.
3. **A `NullPointerException` happens inside a subclass method, called from the parent's constructor. Explain.**
   The parent constructor calls an overridable method; the child's override runs before the child's fields are initialized (they're still null). Don't call overridable methods from constructors.
4. **WildFly logs `java.lang.ClassCastException: com.app.Invoice cannot be cast to com.app.Invoice`. Same class name both sides! Why?**
   The class was loaded by two different class loaders (e.g., the jar is in both the WAR's `WEB-INF/lib` and a WildFly module or another deployment). In the JVM a class's identity = name + class loader. Remove the duplicate jar or fix module dependencies.
5. **You need to switch storage from local disk to S3 in some environments without changing business code. How does OOP help?**
   Business code depends on a `Storage` interface; inject `LocalDisk` or `S3Bucket` via configuration/CDI. This is Dependency Inversion + polymorphism.
6. **A reviewer says your `Bird` base class with `fly()` breaks when you add `Penguin`. What principle and fix?**
   Liskov Substitution: a Penguin can't fly, so it can't substitute a Bird that promises `fly()`. Split capabilities into interfaces (`Flyable`) and only flying birds implement it.

## 14. Practice tasks
> **In one line:** problems to solve on your own so that OOP becomes automatic.
>
> **Picture:** a gym plan: reading about push-ups does nothing, doing them does.

1. Model `Shape` (abstract, `area()`), with `Circle`, `Rectangle`, `Triangle`; put them in a list and print total area.
2. Create an interface `PaymentMethod` with `pay(double amount)`; implement `Card`, `Upi`, `Wallet`; add a default method `receipt()`.
3. Build a `Logger` interface with `ConsoleLogger` and `FileLogger`; a `Service` class receives a `Logger` in its constructor (composition).
4. Show static method hiding vs instance method overriding with a small example and explain the output.
5. Write two interfaces with the same default method and make a class resolve the conflict.

## 14b. How it works inside (built-ins used in this note)
> **In one line:** virtual dispatch (the vtable), constructor traps, the diamond rule and `List.of`, run and explained.
>
> **Picture:** the switchboard behind the universal remote.

_Added 2 Dec 2026. "Inside" code is simplified, but the idea matches HotSpot (the JVM inside OpenJDK)._

### Dynamic dispatch: how `n.send(msg)` finds the right method (the vtable)
**Picture:** every class carries a **menu card** (a numbered list of its methods). Dish number 5 on every notifier's menu is "send". The waiter (the JVM) doesn't care whether you're an `EmailNotifier` or an `SmsNotifier`: he looks at **your** menu card and serves dish number 5 from it.

That menu is the **vtable** (virtual method table):
```
Notifier vtable:        EmailNotifier vtable:      SmsNotifier vtable:
 0 toString  (Object)    0 toString  (Object)       0 toString  (Object)
 1 equals    (Object)    1 equals    (Object)       1 equals    (Object)
 2 hashCode  (Object)    2 hashCode  (Object)       2 hashCode  (Object)
 ...                     ...                        ...
 5 send  → (abstract)    5 send  → Email.send       5 send  → Sms.send
```
- A child's vtable starts as a **copy of the parent's**. Overriding a method replaces that slot; new methods get new slots at the end. So the same method always has the same slot number up the whole family.
- The call compiles to `invokevirtual Notifier.send`. At runtime the JVM does: read the object's class pointer (from its header) → go to that class's vtable → jump to slot 5. Two memory reads and a jump: **O(1)**.
- `private`, `static`, `final` methods and constructors don't need the menu: they use `invokestatic`/`invokespecial`, or are bound directly, because there's only ever one possible target.

**The JIT makes it even cheaper with inline caches:**
- **Monomorphic** call site (only one class ever seen, e.g. always `SmsNotifier`): the JIT inlines `Sms.send` directly with a quick "is it still an SmsNotifier?" check. Basically free.
- **Bimorphic** (two classes seen): two checks, both inlined.
- **Megamorphic** (3+ classes, like the loop over email/SMS/Slack): falls back to the real vtable lookup. Still O(1), just a few nanoseconds slower.

### Interface calls (`invokeinterface`) and the itable
A class can implement many interfaces, so interface methods can't have one fixed slot number across all classes. Each class has an **itable**: a short list of "interface → that interface's method table". An interface call scans that short list for the interface, then jumps to the slot. With inline caching (same as above) it's usually as fast as a virtual call. O(1) in practice (the list is as long as the number of interfaces the class implements).

### `super.salary()`
Compiles to `invokespecial Employee.salary`: **no vtable lookup**. It always calls exactly the parent's version, even if a grandchild overrides `salary()` again. That's why `super.method()` can't be "overridden away".

### Fields are never virtual
`p.name` compiles to `getfield Parent.name`: the compiler picks the field from the **reference type** and bakes its position into the bytecode. A child's `name` is a **second, separate field** in the same object. That's why `Parent p = new Child(); p.name` gives `"parent"`.

### `instanceof`, casts, and `ClassCastException`
- `(String) o` compiles to `checkcast String`. The JVM reads `o`'s class from its header and checks "is this String or a subclass?". If not, it throws `ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String`.
- `o instanceof String str` compiles to an `instanceof` check followed by a `checkcast`, and binds `str` only if it passed.
- HotSpot keeps each class's **primary supers** (its parent chain, up to 8 deep) in a small array, so "is X a subclass of Y?" for classes is one array read: O(1). Interface checks use a short secondary list plus a one-entry cache.
- `null instanceof Anything` is `false`; `(String) null` is allowed and gives `null`.

### Abstract classes and `new`
`new FileProcessor()` is rejected **by the compiler**, and if some tool generated it anyway, the JVM throws `InstantiationError`. An abstract class still has a constructor, which runs (via `super(...)`) every time a concrete child is created.

### Default methods and the diamond
If a class gets the same default method from two interfaces, Java resolves it with three rules:
1. **The class wins:** a method in the class (or its superclasses) beats any interface default.
2. **The more specific interface wins:** if `B extends A` and both have `hello()`, `B`'s version is used.
3. **Otherwise it's a compile error** and the class must override it, optionally picking one with `A.super.hello()`.
```java
interface A { default String hello() { return "A"; } }       // first interface
interface B { default String hello() { return "B"; } }       // second interface, same method
class C implements A, B {  // implements both, so it must settle the clash
    public String hello() { return A.super.hello() + B.super.hello(); } // must choose: "AB"
}
```

### Lambdas: `Runnable task = () -> ...`
A lambda is **not** an anonymous inner class file. The compiler puts the body into a hidden private static method (like `lambda$main$0`) and emits an `invokedynamic` instruction. The first time it runs, `LambdaMetafactory` creates a tiny class implementing `Runnable` that calls that method. After that:
- A lambda that captures **no** variables is created **once** and reused (a singleton).
- A capturing lambda creates a small object holding the captured values. That's why captured locals must be **effectively final**: the lambda holds a copy, so changing the original later would make the two disagree.

### `List.of(a, b, c)`
Returns a special **immutable** list (`ImmutableCollections.ListN`, or `List12` for one or two elements). No growing, no extra capacity. `add`, `remove`, `set` throw `UnsupportedOperationException`. It also **refuses `null`** (`NullPointerException`), unlike `Arrays.asList`. `get(i)` is O(1); `contains` is O(n).

### Covariant return types: bridge methods
If a parent has `Animal create()` and the child overrides it as `Dog create()`, the compiler quietly adds a **bridge method** `Animal create() { return this.create(); }` to the child so old callers (who look for the `Animal`-returning version) still reach the new one. You can see it with `javap -p`.

### `sealed` (Java 17)
`sealed interface Shape permits Circle, Square {}` stores a `PermittedSubclasses` list in the class file. The JVM refuses to load any other class that tries to implement `Shape`. The compiler uses the same list to know a `switch` over `Shape` is exhaustive.

### `final` and performance
`final` on a class or method lets the JIT skip the "could someone have overridden this?" question, but modern JITs already guess this from the loaded classes (Class Hierarchy Analysis). Use `final` for **design** reasons (immutability, safety), not speed.

### Run it yourself: `Day11Inside.java`
A hand-made vtable (a map from method name to code, one per class) shows how one call line runs different code. It's followed by the traps interviewers love: a constructor calling an overridden method, fields and static methods that are **not** virtual, failed casts, the default-method diamond, and `List.of` rules.

**New words:** **dynamic dispatch** means the JVM chooses which method body to run **while the program runs**, based on the real object. A **vtable** (virtual method table) is the per-class list of method addresses it uses for that. **Hiding** happens when a child declares a field or static method with the same name: there is no overriding, and the declared type decides.
```java
import java.util.*;                                         // List, Map, HashMap
import java.util.function.*;                                // Function, Supplier

public class Day11Inside {                                  // dynamic dispatch by hand, and the OOP traps
    // A hand-made "vtable": each class has a table from method name to code.
    static Map<String, Map<String, Supplier<String>>> vtables = new HashMap<>(); // class name -> its method table

    static String call(String className, String method) {   // what the JVM does for n.send()
        return vtables.get(className).get(method).get();    // look up the REAL class's table, run that entry
    }

    static class Parent {                                   // a parent whose constructor calls an overridable method
        String name = "parent";                             // a field (fields are NOT virtual)
        Parent() { describe(); }                            // DANGER: calls a method a child may override
        void describe() { System.out.println("Parent.describe"); } // the parent's version
        static String kind() { return "Parent.kind"; }      // static methods are hidden, not overridden
    }

    static class Child extends Parent {                     // the child
        String name = "child";                              // hides Parent.name
        String label = "ready";                             // initialized only AFTER Parent() finishes
        @Override void describe() { System.out.println("Child.describe sees label=" + label); } // runs too early!
        static String kind() { return "Child.kind"; }       // hides Parent.kind
    }

    interface A { default String hi() { return "A"; } }     // default method in A
    interface B { default String hi() { return "B"; } }     // same default in B: the "diamond"
    static class C implements A, B {                        // must resolve the clash itself
        public String hi() { return A.super.hi() + B.super.hi(); } // pick or combine explicitly
    }

    public static void main(String[] args) {  // the program starts here
        Map<String, Supplier<String>> emailTable = new HashMap<>(); // Email's methods
        emailTable.put("send", () -> "EMAIL sent");         // its own send
        emailTable.put("retry", () -> "default retry");     // inherited entry copied from the parent table
        Map<String, Supplier<String>> smsTable = new HashMap<>(emailTable); // SMS starts as a copy (inheritance)
        smsTable.put("send", () -> "SMS sent");             // ...then overrides one entry
        vtables.put("Email", emailTable); vtables.put("Sms", smsTable); // register both tables
        for (String cls : List.of("Email", "Sms"))          // the same call site...
            System.out.println(cls + ": " + call(cls, "send") + ", " + call(cls, "retry")); // ...different code

        Parent p = new Child();                             // prints during construction: label is still null!
        System.out.println(p.name + " " + ((Child) p).name + " " + p.kind() + " " + Child.kind()); // fields/statics follow the DECLARED type

        Object o = "text";                                  // really a String
        try { Integer i = (Integer) o; } catch (ClassCastException e) { System.out.println("ClassCastException"); } // checked at run time
        if (o instanceof String s && !s.isEmpty()) System.out.println("pattern match: " + s.length()); // safe cast + test

        System.out.println(new C().hi());                   // AB

        List<String> fixed = List.of("a", "b");             // an unmodifiable list
        try { fixed.add("c"); } catch (UnsupportedOperationException e) { System.out.println("List.of is unmodifiable"); }  // expected exception: List.of cannot change
        try { List.of("a", null); } catch (NullPointerException e) { System.out.println("List.of rejects null"); }  // expected exception: List.of does not allow null

        Function<Integer, Integer> twice = x -> x * 2;      // a lambda: an object with one method
        Runnable r = () -> System.out.println("lambda ran: " + twice.apply(21)); // captures twice
        r.run();                                            // lambda ran: 42
    }
}
```
Output (JDK 21, run on 4 Dec 2026):
```
Email: EMAIL sent, default retry
Sms: SMS sent, default retry
Child.describe sees label=null
parent child Parent.kind Child.kind
ClassCastException
pattern match: 4
AB
List.of is unmodifiable
List.of rejects null
lambda ran: 42
```
**What the output teaches:**
- The same call `call(cls, "send")` ran different code for Email and SMS. That's dynamic dispatch, and an inherited method is simply the same table entry copied down.
- `Child.describe sees label=null`: the **parent constructor runs first** and called the overridden method before the child's fields were set. Never call overridable methods from a constructor; make them `private` or `final`.
- `p.name` printed `parent` and `p.kind()` printed `Parent.kind`, even though `p` is a Child. Fields and static methods use the **declared** type. Only instance methods are virtual.
- A wrong cast compiles but throws `ClassCastException` at run time. `instanceof` with a pattern (`o instanceof String s`) tests and casts in one step.
- When two interfaces give the same default method, the class **must** override it, and it can call `A.super.hi()` to pick one.
- `List.of` lists can't be changed (`add` throws `UnsupportedOperationException`) and refuse `null` elements.

## 14c. Corrections and precision notes
> **In one line:** corrections and exact facts about the OOP pillars.
>
> **Picture:** a red-pen correction in the margin.

- **Section 10, "interface calls are also O(1)":** true in practice. Strictly, the itable lookup scans the list of interfaces the class implements (see 14b), but inline caches usually avoid even that.
- **Section 11, "calling an overridable method from a constructor":** here's what that bug actually looks like, because it surprises people:
```java
public class CtorTrap {  // shows the constructor trap
    static class Parent {  // parent class
        Parent() { describe(); }                         // calls an overridable method too early
        void describe() { System.out.println("parent"); } // parent version
    }
    static class Child extends Parent {  // child class
        private String name = "child";                   // assigned only AFTER Parent() finishes
        @Override void describe() { System.out.println("name = " + name); } // child version
    }
    public static void main(String[] args) {  // the program starts here
        new Child();                                     // prints "name = null", not "name = child"
    }
}
```
   `Parent()` runs before `Child`'s field initializers, but dynamic dispatch already calls `Child.describe()`, which sees `name` still at its default `null`. Make such methods `private` or `final`, or don't call them from constructors.
- **Section 8, `final` table:** two more uses worth knowing: a `final` **parameter** can't be reassigned inside the method, and lambdas and inner classes can only capture **effectively final** locals (see 14b, lambdas).
- **Section 4, `Employee` uses `double` for salaries:** good for the demo, but real payroll code should use `long` paise or `BigDecimal` (Day 2 money rule).

## 14d. More scenario-based questions
> **In one line:** real work situations where OOP decides whether the system is correct and fast.
>
> **Picture:** a fire drill: you practise the situation calmly now, so you know what to do when it happens for real.

7. **A JSON library logs "Cannot construct instance of `Notifier` (no Creators, like default constructor, exist): abstract types either need to be mapped to concrete types...". What's going on?**
   The JSON says "make a Notifier", but `Notifier` is abstract, so there's nothing to instantiate. Tell the library which concrete subclass to use, for example with a type field (`@JsonTypeInfo` + `@JsonSubTypes` in Jackson), or deserialize into the concrete class.
8. **A teammate adds a `default void close()` to an interface used by 40 classes. One class already extends a parent with a `close()` that does something different. Which `close()` runs for that class?**
   The parent class's `close()`. Rule 1: **class wins** over interface defaults. That's deliberate, so adding a default method can't silently change existing classes.
9. **Performance tests show a hot `for (Shape s : shapes) total += s.area();` loop got 30% slower after a fourth `Shape` subclass was added to the list. Why could that be?**
   The call site went from bimorphic (two types, inlined) to megamorphic (vtable lookup every time, no inlining). Usually not worth fixing, but in very hot code you can group objects by type or restructure the computation.
10. **After a refactor, `class Admin extends User` breaks because `User.getRoles()` now returns an unmodifiable list and `Admin` used to add to it. Which principle is this, and what design avoids it?**
   It's the **fragile base class** problem: a child depending on the parent's internal behaviour. Composition (Admin **has** a User and adds its own roles), or a clearly documented extension point in the parent, avoids it.

**Practice:** solve [day-11-practice-problems.md](day-11-practice-problems.md), a set of 12 contest-style problems with tested solutions.

## 14e. Step-by-step traces you can run (verified on JDK 21)
> **In one line:** five small programs inside one that print which method, field or step Java really picks.
>
> **Picture:** a slow-motion replay of a cricket shot: you see every movement that was too fast to notice live.

The program prints what Java picks at each call, so you can see the rules instead of memorising them.

| Trace | What it shows | What to look for |
|---|---|---|
| 1 | Building a `B` (child of `A`) | `A()` runs first and already calls B's `show()`, when `extra` is still `null` |
| 2 | Method vs field vs static | Methods follow the object; fields and static methods follow the reference type or class |
| 3 | Template method | Steps 1 and 3 come from the parent; step 2 comes from the child |
| 4 | `instanceof` patterns and a bad cast | `null` matches nothing; casting 42 to `String` throws |
| 5 | One loop over different classes | The same call `x.show()` runs different code per object |

```java
import java.util.*;                                             // List

public class Day11Trace {                                       // prints which method or field Java really picks, step by step
    static class A {                                            // the parent
        String name = "A.name";                                 // a field (not polymorphic)
        A() { System.out.println("  A() constructor runs, calling show() -> " + show()); } // calls an overridable method early
        String show() { return "A.show"; }                      // an instance method (polymorphic)
        static String kind() { return "A.kind"; }               // a static method (hidden, not overridden)
        String hello() { return "A.hello"; }                    // used by super calls below
    }
    static class B extends A {                                  // the child
        String name = "B.name";                                 // hides A.name
        String extra = "ready";                                 // set only after A() finishes
        B() { super(); System.out.println("  B() constructor body runs, extra = " + extra); } // super() runs first
        @Override String show() { return "B.show (extra = " + extra + ")"; } // overrides show
        static String kind() { return "B.kind"; }               // hides A.kind
        @Override String hello() { return "B.hello + " + super.hello(); } // calls the parent's version
    }
    static abstract class Job {                                 // a template method
        final void run(String f) {                              // fixed steps
            System.out.println("  step 1: check " + f);         // always first
            work(f);                                            // the step that varies
            System.out.println("  step 3: done " + f);          // always last
        }
        abstract void work(String f);                           // filled in by children
    }
    static class Pdf extends Job { void work(String f) { System.out.println("  step 2: parse PDF " + f); } } // one child
    public static void main(String[] args) {                    // run every trace
        System.out.println("Trace 1: new B() - construction order"); // heading
        A ref = new B();                                        // parent reference, child object
        System.out.println("Trace 2: what does each call pick? (reference type A, object type B)"); // heading
        System.out.println("  ref.show()  -> " + ref.show() + "   (method: the OBJECT decides)"); // dynamic dispatch
        System.out.println("  ref.name    -> " + ref.name + "   (field: the REFERENCE type decides)"); // hiding
        System.out.println("  ((B) ref).name -> " + ((B) ref).name); // the child's field after a downcast
        System.out.println("  A.kind()    -> " + A.kind() + ", B.kind() -> " + B.kind() + "   (static: the class decides)"); // static
        System.out.println("  ref.hello() -> " + ref.hello()); // super call inside the override
        System.out.println("Trace 3: the template method"); // heading
        Job j = new Pdf();                                      // parent type, child object
        j.run("invoice.pdf");                                   // steps 1, 2 (child), 3
        System.out.println("Trace 4: instanceof and casts");    // heading
        Object[] things = {"text", 42, null, new B()};          // different kinds of values
        for (Object o : things) {                               // check each one
            String what = (o instanceof String s) ? "a String of length " + s.length() : (o instanceof A a) ? "an A whose show() is " + a.show() : "not a String or an A"; // pattern matching
            String label = (o instanceof B) ? "a new B()" : String.valueOf(o); // B has no toString, so name it by hand
            System.out.println("  " + label + " -> " + what);   // one line per value
        }
        try { Object n = 42; String bad = (String) n; System.out.println(bad); } catch (ClassCastException e) { System.out.println("  (String) 42 -> ClassCastException"); } // wrong downcast
        System.out.println("Trace 5: one loop, many classes");  // heading
        List<A> all = List.of(new A(), new B());                // the constructors print as well
        for (A x : all) System.out.println("  " + x.getClass().getSimpleName() + ".show() -> " + x.show()); // dynamic dispatch in a loop
    }
}
```
```text
Trace 1: new B() - construction order
  A() constructor runs, calling show() -> B.show (extra = null)
  B() constructor body runs, extra = ready
Trace 2: what does each call pick? (reference type A, object type B)
  ref.show()  -> B.show (extra = ready)   (method: the OBJECT decides)
  ref.name    -> A.name   (field: the REFERENCE type decides)
  ((B) ref).name -> B.name
  A.kind()    -> A.kind, B.kind() -> B.kind   (static: the class decides)
  ref.hello() -> B.hello + A.hello
Trace 3: the template method
  step 1: check invoice.pdf
  step 2: parse PDF invoice.pdf
  step 3: done invoice.pdf
Trace 4: instanceof and casts
  A() constructor runs, calling show() -> B.show (extra = null)
  B() constructor body runs, extra = ready
  text -> a String of length 4
  42 -> not a String or an A
  null -> not a String or an A
  a new B() -> an A whose show() is B.show (extra = ready)
  (String) 42 -> ClassCastException
Trace 5: one loop, many classes
  A() constructor runs, calling show() -> A.show
  A() constructor runs, calling show() -> B.show (extra = null)
  B() constructor body runs, extra = ready
  A.show() -> A.show
  B.show() -> B.show (extra = ready)
```
**What to notice:**
- In Trace 1, `extra = null` inside the parent constructor. That is the constructor trap from section 14c: never call an overridable method from a constructor.
- In Trace 2, `ref.name` gave `A.name` even though the object is a `B`. Only methods are polymorphic.
- `super.hello()` let B reuse A's code and add to it, instead of copying it.

## 14f. Every built-in method in this note: simple equivalent, time and space
> **In one line:** the library pieces behind this note (instanceof, casts, List.of, views, lambdas) as plain Java, with their cost.
>
> **Picture:** a recipe card next to a ready-made sauce packet: you see what is inside the packet.

| Built-in | What it does | Simple equivalent | Time | Extra space |
|---|---|---|---|---|
| `o instanceof T` / `T.class.isInstance(o)` | is o a T (or a child of T, or does it implement T)? | false for null; walk up the class's parents and their interfaces | O(depth); the JVM caches it, so about O(1) | O(1) |
| `(T) o` | a downcast | the same check; throw `ClassCastException` if false | about O(1) | O(1) |
| an overridden call `ref.show()` | runs the object's version | look up `show` in the object's class table (vtable) | O(1) | O(1) |
| `super.m()` | the parent's version | a direct call, no table lookup | O(1) | O(1) |
| `List.of(a, b)` | a small list that can never change and rejects null | copy into a private array; `add` throws | O(n) | O(n) |
| `Collections.unmodifiableList(l)` | a read-only view of l | a wrapper that forwards reads and throws on writes | O(1) | O(1) |
| `List.copyOf(l)` | a read-only copy | copy the elements once | O(n) | O(n) |
| a lambda `() -> ...` | an object for a one-method interface | an anonymous class with that one method | O(1) to create | O(1) |
| `Comparator.comparingInt(f)` | compares by a number taken from each item | `(a, b) -> Integer.compare(f(a), f(b))` | O(1) per compare | O(1) |

The program checks the plain `instanceof` walk against `Class.isInstance` for 56 value-and-type pairs, and shows the view-versus-copy difference.

```java
import java.util.*;                                             // List, ArrayList, Collections, Comparator
import java.util.function.*;                                    // Supplier

public class Day11Builtins {                                    // the library pieces used in this note, against plain versions
    static final class MyImmutableList<T> {                     // the idea behind List.of: copy once, never allow changes
        private final Object[] items;                           // a private copy
        @SafeVarargs MyImmutableList(T... xs) {                 // take any number of items
            for (T x : xs) Objects.requireNonNull(x);           // List.of rejects null
            items = xs.clone();                                 // copy, so the caller's array cannot change us
        }
        @SuppressWarnings("unchecked") T get(int i) { return (T) items[i]; } // read only
        int size() { return items.length; }                     // how many
        void add(T x) { throw new UnsupportedOperationException(); } // no changes allowed
    }
    static boolean myInstanceOf(Object o, Class<?> c) {         // what o instanceof C checks
        if (o == null) return false;                            // null is never an instance
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) { // walk up the parent chain
            if (k == c) return true;                            // found the class
            for (Class<?> i : k.getInterfaces()) if (c.isAssignableFrom(i)) return true; // or one of its interfaces
        }
        return false;                                           // no match anywhere
    }
    interface Shape { double area(); }                          // a functional interface (one abstract method)
    public static void main(String[] args) {                    // compare each plain version with the JDK
        int bad = 0;                                            // mismatches
        Object[] values = {"s", 1, 2.5, new ArrayList<String>(), List.of(1), null, new StringBuilder()}; // assorted objects
        Class<?>[] types = {Object.class, String.class, Number.class, Integer.class, List.class, Collection.class, CharSequence.class, Comparable.class}; // assorted types
        for (Object v : values) for (Class<?> t : types) if (t.isInstance(v) != myInstanceOf(v, t)) bad++; // compare with Class.isInstance (the same test as instanceof)
        MyImmutableList<String> mine = new MyImmutableList<>("a", "b"); // plain immutable list
        List<String> lib = List.of("a", "b");                   // the library one
        if (mine.size() != lib.size() || !mine.get(1).equals(lib.get(1))) bad++; // same contents
        boolean libThrows = false, mineThrows = false;          // do both refuse changes?
        try { lib.add("c"); } catch (UnsupportedOperationException e) { libThrows = true; } // library refuses
        try { mine.add("c"); } catch (UnsupportedOperationException e) { mineThrows = true; } // plain refuses
        if (libThrows != mineThrows) bad++;                     // compare
        System.out.println("checks: 56 instanceof pairs + List.of behaviour, mismatches = " + bad); // expect 0
        Shape lambda = () -> 3.0 * 2.0;                         // a lambda implementing Shape
        Shape anon = new Shape() { public double area() { return 3.0 * 2.0; } }; // the same thing written the long way
        System.out.println("lambda area = " + lambda.area() + ", anonymous class area = " + anon.area()); // same behaviour
        List<String> backing = new ArrayList<>(List.of("x"));   // a changeable list
        List<String> view = Collections.unmodifiableList(backing); // a read-only VIEW of it
        List<String> copy = List.copyOf(backing);               // a read-only COPY of it
        backing.add("y");                                       // change the original
        System.out.println("after backing.add: view = " + view + ", copy = " + copy); // the view sees the change, the copy does not
        Comparator<String> byLength = Comparator.comparingInt(String::length); // another functional interface
        List<String> words = new ArrayList<>(List.of("ccc", "a", "bb")); // to sort
        words.sort(byLength);                                   // uses compare() of the lambda
        System.out.println("sorted by length: " + words);       // [a, bb, ccc]
        Supplier<String> lazy = () -> "made only when asked";   // nothing runs yet
        System.out.println("supplier: " + lazy.get());          // runs now
    }
}
```
```text
checks: 56 instanceof pairs + List.of behaviour, mismatches = 0
lambda area = 6.0, anonymous class area = 6.0
after backing.add: view = [x, y], copy = [x]
sorted by length: [a, bb, ccc]
supplier: made only when asked
```
**What to notice:**
- Zero mismatches: `instanceof` really is "walk up the parents and interfaces, and say no for null".
- A lambda and an anonymous class behave the same here. The lambda is just shorter.
- The unmodifiable **view** showed `y` after the original list changed; the **copy** did not. Return `List.copyOf(...)` when callers must never see later changes.

## 15. Quick revision
> **In one line:** the whole note squeezed into a few lines for the night before an interview.
>
> **Picture:** the label on a jar: one glance tells you what is inside.

- A PIE: Abstraction (what not how), Polymorphism (one call, many behaviours), Inheritance (`extends`, IS-A), Encapsulation (private data + methods).
- One class parent only; many interfaces.
- Overload = compile-time; override = runtime, same signature, `@Override`, not for static/private/final.
- Fields and static methods use the reference type; instance methods use the object type.
- Abstract class: state + constructors + partial code, one parent. Interface: contract, default/static/private methods, many.
- Prefer composition (HAS-A) over inheritance; depend on interfaces.
- `super(...)` first line; don't call overridable methods in constructors.

**Next:** Big-O notation, the language for measuring how fast code is.
