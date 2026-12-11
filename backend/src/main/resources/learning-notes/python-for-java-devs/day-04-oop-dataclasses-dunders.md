# Python Day 4: OOP, Dataclasses and Dunder Methods

**Goal:** write Python classes with Java instincts but Python habits: constructors, no real private, class versus instance attributes, properties instead of getters, the "dunder" (double underscore) methods that replace toString, equals, hashCode and Comparable, operator overloading, inheritance, abstract classes, protocols, dataclasses (the Python record), enums and slots.

**Facts used today (from official docs, read without saving):**
- **Python tutorial, Classes:** there are no private members, only the convention of a leading underscore; names starting with two underscores are name-mangled to `_ClassName__name`; class attributes are shared by all instances.
- **Python reference, Data model:** `__repr__` and `__str__` give text forms; a class that defines `__eq__` without `__hash__` gets `__hash__ = None` and becomes unhashable; rich comparisons `__lt__` and friends return `NotImplemented` for unsupported types; `__len__`, `__getitem__`, `__contains__` and `__iter__` make a class act like a container.
- **Python docs, dataclasses:** `@dataclass` generates `__init__`, `__repr__` and `__eq__`; `frozen=True` makes instances immutable and hashable; `order=True` adds comparisons that compare fields in order as tuples; mutable defaults need `field(default_factory=...)`; `__post_init__` runs after the generated `__init__`.
- **Python docs, abc, enum and functools.total_ordering:** `ABC` with `@abstractmethod` prevents instantiating incomplete classes; `Enum` members are singletons with a name and a value; `total_ordering` fills in the missing comparisons from `__eq__` and one of them.

**How this note was verified:** every Python block was run with python3 and its real output is shown. Every Java equivalent was compiled with JDK 21.

**Read this with:** [Java Day 10](../java-dsa/day-10-classes-and-objects.md) (Java classes and objects), [Java Day 11](../java-dsa/day-11-oop-pillars.md) (OOP pillars).

## 1. A class: __init__ and self
> **In one line:** __init__ is the constructor, self is this, and attributes appear when you assign them.
>
> **Picture:** a cookie cutter (the class) and the cookies (objects), where each cookie can get its own sprinkles later.

There are no field declarations: `self.name = name` inside `__init__` creates the attribute. `self` is written explicitly as the first parameter of every method. You create an object by calling the class like a function, with no `new`.

**Python:**

```python
class User:
    def __init__(self, name, age):
        self.name = name
        self.age = age
    def greet(self):
        return f"Hi, I am {self.name}, {self.age}"
u = User("Anu", 25)
print(u.greet(), u.name)
u.email = "anu@example.com"     # attributes can be added later
print(u.email, vars(u))
```

**Output:**

```text
Hi, I am Anu, 25 Anu
anu@example.com {'name': 'Anu', 'age': 25, 'email': 'anu@example.com'}
```

**Java equivalent:**

```java
class User { // fields must be declared
    private final String name; private final int age; // declared types
    User(String name, int age) { this.name = name; this.age = age; } // constructor
    String greet() { return "Hi, I am " + name + ", " + age; } // method
} // end User
```

## 2. No private: the underscore conventions
> **In one line:** one underscore means "internal, please do not touch"; two underscores trigger name mangling to avoid clashes in subclasses.
>
> **Picture:** a "staff only" sign on an unlocked door: polite people stay out.

Python trusts the caller. `_balance` is a convention. `__secret` is renamed to `_Account__secret`, which prevents accidental clashes in subclasses but is not security. Java `private` is enforced by the compiler.

**Python:**

```python
class Account:
    def __init__(self):
        self._balance = 100
        self.__pin = 1234
a = Account()
print(a._balance)
try:
    print(a.__pin)
except AttributeError as e:
    print("AttributeError:", e)
print(a._Account__pin)
```

**Output:**

```text
100
AttributeError: 'Account' object has no attribute '__pin'
1234
```

**Java equivalent:**

```java
class Account { // real encapsulation
    private int balance = 100; // compiler-enforced
    private int pin = 1234; // not reachable from outside without reflection
    int balance() { return balance; } // expose read access on purpose
} // end Account
```

## 3. Class attributes versus instance attributes
> **In one line:** an attribute set in the class body is shared, like static; one set on self belongs to that object.
>
> **Picture:** a family car (shared) versus each person's own bicycle.

Reading `obj.x` looks at the instance first, then the class. Assigning `obj.x = ...` creates an instance attribute that hides the class one. The trap: a mutable class attribute (a list) is shared by every instance, just like a static list in Java.

**Python:**

```python
class Dog:
    species = "canis"          # shared, like static
    tricks = []                # shared mutable: a trap
    def __init__(self, name):
        self.name = name
a, b = Dog("rex"), Dog("max")
a.tricks.append("sit")
print(b.tricks)
a.species = "wolf"             # creates an instance attribute on a only
print(a.species, b.species, Dog.species)
```

**Output:**

```text
['sit']
wolf canis canis
```

**Java equivalent:**

```java
class Dog { // static versus instance
    static String species = "canis"; // one per class
    static List<String> tricks = new ArrayList<>(); // shared by all dogs, same trap
    String name; // one per object
    Dog(String name) { this.name = name; } // constructor
} // end Dog
```

## 4. Instance methods, @classmethod and @staticmethod
> **In one line:** classmethods receive the class and make good factory methods; staticmethods receive nothing and are plain functions in a namespace.
>
> **Picture:** a factory's front desk (classmethod) that knows which factory it is in, versus a calculator on the wall (staticmethod).

Java static factories like `User.of(...)` map to `@classmethod`, which works correctly for subclasses because it receives `cls`. `@staticmethod` is rarely needed; a module-level function is usually more Pythonic.

**Python:**

```python
class Temp:
    def __init__(self, celsius):
        self.celsius = celsius
    @classmethod
    def from_fahrenheit(cls, f):
        return cls((f - 32) * 5 / 9)
    @staticmethod
    def is_freezing(c):
        return c <= 0
t1 = Temp.from_fahrenheit(212)
print(t1.celsius, Temp.is_freezing(-3), type(t1).__name__)
```

**Output:**

```text
100.0 True Temp
```

**Java equivalent:**

```java
record Temp(double celsius) { // a record with a static factory
    static Temp fromFahrenheit(double f) { return new Temp((f - 32) * 5 / 9); } // like a classmethod
    static boolean isFreezing(double c) { return c <= 0; } // like a staticmethod
} // end Temp
```

## 5. @property instead of getters and setters
> **In one line:** start with a public attribute; when you need checks later, turn it into a property and no caller changes.
>
> **Picture:** a shop window that looks like an open shelf, but a hidden assistant checks every item you take.

Java writes `getAge()` and `setAge()` up front, just in case. Python uses plain attributes and switches to `@property` only when logic is needed; callers still write `p.age`. A property without a setter is read-only.

**Python:**

```python
class Person:
    def __init__(self, age):
        self.age = age               # goes through the setter
    @property
    def age(self):
        return self._age
    @age.setter
    def age(self, value):
        if value < 0:
            raise ValueError("age must be >= 0")
        self._age = value
    @property
    def is_adult(self):
        return self._age >= 18
p = Person(20)
p.age = 17
print(p.age, p.is_adult)
try:
    p.age = -1
except ValueError as e:
    print("ValueError:", e)
```

**Output:**

```text
17 False
ValueError: age must be >= 0
```

**Java equivalent:**

```java
class Person { // the getter and setter pair
    private int age; // the field
    Person(int age) { setAge(age); } // validate in the constructor too
    int getAge() { return age; } // getter
    void setAge(int v) { if (v < 0) throw new IllegalArgumentException("age must be >= 0"); age = v; } // setter with a check
    boolean isAdult() { return age >= 18; } // a derived value
} // end Person
```

## 6. __repr__ and __str__: the toString pair
> **In one line:** __repr__ is for developers and should look like code; __str__ is for users; print uses __str__ and falls back to __repr__.
>
> **Picture:** a passport (repr: exact details) and a name badge (str: friendly).

Always write `__repr__`; containers like lists show their items with `repr`. The `!r` in an f-string calls `repr`.

**Python:**

```python
class Money:
    def __init__(self, amount, cur):
        self.amount, self.cur = amount, cur
    def __repr__(self):
        return f"Money({self.amount!r}, {self.cur!r})"
    def __str__(self):
        return f"{self.amount:.2f} {self.cur}"
m = Money(5, "INR")
print(m)
print(repr(m), [m])
print(f"{m!r}")
```

**Output:**

```text
5.00 INR
Money(5, 'INR') [Money(5, 'INR')]
Money(5, 'INR')
```

**Java equivalent:**

```java
record Money(double amount, String cur) { // a record writes toString for you
    @Override public String toString() { return String.format("%.2f %s", amount, cur); } // the user view
} // end Money
```

## 7. __eq__ and __hash__: the equals and hashCode pair
> **In one line:** define __eq__ for value equality and __hash__ from the same fields; defining only __eq__ makes the class unhashable.
>
> **Picture:** two concert tickets with the same seat number are "equal", and they must also go into the same pigeonhole.

Without `__eq__`, `==` falls back to identity, like Java without `equals`. If you define `__eq__`, Python sets `__hash__` to `None` so you cannot put a broken object into a set; Java silently lets you break the contract. Return `NotImplemented` for other types so Python can try the other side.

**Python:**

```python
class Point:
    def __init__(self, x, y):
        self.x, self.y = x, y
    def __eq__(self, other):
        if not isinstance(other, Point):
            return NotImplemented
        return (self.x, self.y) == (other.x, other.y)
print(Point(1, 2) == Point(1, 2), Point(1, 2) == "p")
try:
    {Point(1, 2)}
except TypeError as e:
    print("TypeError:", e)
class HPoint(Point):
    def __hash__(self):
        return hash((self.x, self.y))
print(len({HPoint(1, 2), HPoint(1, 2)}))
```

**Output:**

```text
True False
TypeError: unhashable type: 'Point'
1
```

**Java equivalent:**

```java
class Point { // the classic pair
    final int x, y; // fields used in both methods
    Point(int x, int y) { this.x = x; this.y = y; } // constructor
    @Override public boolean equals(Object o) { return o instanceof Point p && p.x == x && p.y == y; } // value equality
    @Override public int hashCode() { return Objects.hash(x, y); } // same fields as equals
} // end Point
```

## 8. Ordering: __lt__ and total_ordering (Comparable)
> **In one line:** define __eq__ and __lt__, add @total_ordering, and sorted, min, max and < all work.
>
> **Picture:** a ranking rule written once on the referee's card, used by every match.

`sorted` only needs `__lt__`. `functools.total_ordering` derives `<=`, `>` and `>=`. Often a key function (Day 2) is simpler than making a class comparable, like a `Comparator` instead of `Comparable`.

**Python:**

```python
from functools import total_ordering
@total_ordering
class Version:
    def __init__(self, s):
        self.parts = tuple(int(p) for p in s.split("."))
    def __eq__(self, o):
        return self.parts == o.parts
    def __lt__(self, o):
        return self.parts < o.parts
    def __repr__(self):
        return ".".join(map(str, self.parts))
vs = [Version("1.10.0"), Version("1.2.9"), Version("1.2.10")]
print(sorted(vs), max(vs), Version("2.0") >= Version("1.99"))
```

**Output:**

```text
[1.2.9, 1.2.10, 1.10.0] 1.10.0 True
```

**Java equivalent:**

```java
record Version(int[] parts) implements Comparable<Version> { // Comparable is the Java way
    static Version of(String s) { return new Version(Arrays.stream(s.split("\\.")).mapToInt(Integer::parseInt).toArray()); } // parse
    public int compareTo(Version o) { return Arrays.compare(parts, o.parts); } // lexicographic like tuples
} // end Version
```

## 9. Container dunders: len, indexing, in and for
> **In one line:** __len__, __getitem__, __contains__ and __iter__ let your class work with len(), [], in and for loops.
>
> **Picture:** fitting a standard plug on your device so it works in every socket.

This is how Python does interfaces without declaring them: the built-ins call the dunder. Java needs `implements Iterable<T>` to use for-each.

**Python:**

```python
class Playlist:
    def __init__(self, *songs):
        self._songs = list(songs)
    def __len__(self):
        return len(self._songs)
    def __getitem__(self, i):
        return self._songs[i]
    def __contains__(self, s):
        return s in self._songs
    def __iter__(self):
        return iter(self._songs)
p = Playlist("a", "b", "c")
print(len(p), p[0], p[-1], p[0:2], "b" in p, list(p))
print(bool(Playlist()))      # __len__ 0 makes it falsy
```

**Output:**

```text
3 a c ['a', 'b'] True ['a', 'b', 'c']
False
```

**Java equivalent:**

```java
class Playlist implements Iterable<String> { // explicit interface
    private final List<String> songs; // storage
    Playlist(String... s) { songs = List.of(s); } // varargs constructor
    int size() { return songs.size(); } // len
    String get(int i) { return songs.get(i); } // indexing
    boolean contains(String s) { return songs.contains(s); } // in
    public Iterator<String> iterator() { return songs.iterator(); } // for-each support
} // end Playlist
```

## 10. Operator overloading
> **In one line:** __add__, __mul__, __neg__ and friends let your objects use +, * and -.
>
> **Picture:** teaching the calculator a new kind of number.

Java has no operator overloading (only `+` on strings). Return `NotImplemented` for unsupported types. `__radd__` handles `3 + v` when the left side does not know your type; it also lets `sum()` work, since `sum` starts from `0`.

**Python:**

```python
class Vec:
    def __init__(self, x, y):
        self.x, self.y = x, y
    def __add__(self, o):
        return Vec(self.x + o.x, self.y + o.y)
    def __radd__(self, o):
        return self if o == 0 else NotImplemented
    def __mul__(self, k):
        return Vec(self.x * k, self.y * k)
    def __neg__(self):
        return Vec(-self.x, -self.y)
    def __repr__(self):
        return f"Vec({self.x}, {self.y})"
print(Vec(1, 2) + Vec(3, 4), Vec(1, 2) * 3, -Vec(1, 2))
print(sum([Vec(1, 1), Vec(2, 2)]))
```

**Output:**

```text
Vec(4, 6) Vec(3, 6) Vec(-1, -2)
Vec(3, 3)
```

**Java equivalent:**

```java
record Vec(int x, int y) { // named methods instead of operators
    Vec plus(Vec o) { return new Vec(x + o.x, y + o.y); } // +
    Vec times(int k) { return new Vec(x * k, y * k); } // *
    Vec negate() { return new Vec(-x, -y); } // unary minus
} // end Vec
```

## 11. Inheritance, super() and the MRO
> **In one line:** a class lists its parents in brackets, overrides methods by redefining them, and calls the parent with super().
>
> **Picture:** a family recipe passed down, where each generation changes one step and keeps the rest.

Python allows multiple inheritance; the method resolution order (MRO) decides which parent wins, left to right. Java allows one superclass plus many interfaces with default methods. There is no `@Override` keyword; a typo silently creates a new method (Python 3.12 added `typing.override` for type checkers).

**Python:**

```python
class Animal:
    def __init__(self, name):
        self.name = name
    def speak(self):
        return "..."
    def intro(self):
        return f"{self.name} says {self.speak()}"
class Dog(Animal):
    def __init__(self, name, breed):
        super().__init__(name)
        self.breed = breed
    def speak(self):
        return "woof"
d = Dog("rex", "lab")
print(d.intro(), isinstance(d, Animal), issubclass(Dog, Animal))
class A:
    def who(self): return "A"
class B(A):
    def who(self): return "B"
class C(A):
    def who(self): return "C"
class D(B, C): pass
print(D().who(), [k.__name__ for k in D.__mro__])
```

**Output:**

```text
rex says woof True True
B ['D', 'B', 'C', 'A', 'object']
```

**Java equivalent:**

```java
class Animal { // base class
    final String name; Animal(String name) { this.name = name; } // constructor
    String speak() { return "..."; } // overridable
    String intro() { return name + " says " + speak(); } // template method
} // end Animal
class Dog extends Animal { // single inheritance
    Dog(String name) { super(name); } // call the parent constructor
    @Override String speak() { return "woof"; } // the compiler checks the override
} // end Dog
```

## 12. Abstract classes, duck typing and Protocol
> **In one line:** ABC with @abstractmethod is Java abstract; duck typing means any object with the right methods works; Protocol writes that down for type checkers.
>
> **Picture:** a job advert: "must be able to drive" (Protocol) versus "must be a member of the drivers' union" (an interface you must declare).

`abc.ABC` blocks instantiating a class with unimplemented abstract methods, at creation time rather than compile time. Most Python code relies on duck typing: if it has `.read()`, it is file-like. `typing.Protocol` (Day 8) gives structural typing, which Java does not have: a class matches without declaring `implements`.

**Python:**

```python
from abc import ABC, abstractmethod
class Shape(ABC):
    @abstractmethod
    def area(self): ...
    def describe(self):
        return f"{type(self).__name__} with area {self.area()}"
class Square(Shape):
    def __init__(self, s): self.s = s
    def area(self): return self.s * self.s
print(Square(3).describe())
try:
    Shape()
except TypeError as e:
    print("TypeError:", str(e).split(" with")[0])
class Duck:
    def quack(self): return "quack"
class Robot:
    def quack(self): return "beep quack"
print([x.quack() for x in (Duck(), Robot())])
```

**Output:**

```text
Square with area 9
TypeError: Can't instantiate abstract class Shape
['quack', 'beep quack']
```

**Java equivalent:**

```java
abstract class Shape { // cannot be instantiated
    abstract double area(); // subclasses must implement
    String describe() { return getClass().getSimpleName() + " with area " + area(); } // shared code
} // end Shape
interface Quacker { String quack(); } // Java needs a declared interface
class Duck implements Quacker { public String quack() { return "quack"; } } // must say implements
```

## 13. dataclasses: the Python record
> **In one line:** @dataclass writes __init__, __repr__ and __eq__ from annotated fields; frozen and order add immutability and comparisons.
>
> **Picture:** a form with labelled boxes: fill it once and the copier, the filing clerk and the comparer all know the layout.

`@dataclass(frozen=True)` is the closest thing to a Java `record`: immutable and hashable. `order=True` compares field by field like a tuple. Never write `tags: list = []`; use `field(default_factory=list)`. `__post_init__` is the compact constructor where you validate. `dataclasses.replace` makes a modified copy (Java: a wither).

**Python:**

```python
from dataclasses import dataclass, field, replace, asdict
@dataclass(frozen=True, order=True)
class Employee:
    dept: str
    salary: int
    name: str = field(compare=False)
    tags: tuple = ()
    def __post_init__(self):
        if self.salary < 0:
            raise ValueError("salary must be >= 0")
e1 = Employee("eng", 90, "anu")
e2 = Employee("eng", 80, "bala")
print(e1)
print(sorted([e1, e2])[0].name, e1 == replace(e1, name="other"))
print(len({e1, e1}), asdict(e2))
try:
    e1.salary = 1
except Exception as ex:
    print(type(ex).__name__)
@dataclass
class Team:
    members: list = field(default_factory=list)
print(Team(), Team().members is Team().members)
```

**Output:**

```text
Employee(dept='eng', salary=90, name='anu', tags=())
bala True
1 {'dept': 'eng', 'salary': 80, 'name': 'bala', 'tags': ()}
FrozenInstanceError
Team(members=[]) False
```

**Java equivalent:**

```java
record Employee(String dept, int salary, String name) implements Comparable<Employee> { // immutable and hashable
    Employee { if (salary < 0) throw new IllegalArgumentException("salary must be >= 0"); } // compact constructor
    public int compareTo(Employee o) { // order=True compares field by field
        int c = dept.compareTo(o.dept); return c != 0 ? c : Integer.compare(salary, o.salary); // dept, then salary
    } // end compareTo
    Employee withName(String n) { return new Employee(dept, salary, n); } // like dataclasses.replace
} // end Employee
```

One difference: `field(compare=False)` left `name` out of `==` and ordering, so `e1 == replace(e1, name="other")` is `True`; a Java record always includes every component in `equals`.

## 14. Enum
> **In one line:** Enum members are singletons with a name and a value, compared with is or ==.
>
> **Picture:** a fixed set of traffic-light colours: you cannot invent a fourth one.

Python enums can be iterated, looked up by value `Color(2)` or by name `Color["RED"]`. `auto()` assigns values. Java enums can hold fields and methods; Python enums can too.

**Python:**

```python
from enum import Enum, auto
class Status(Enum):
    NEW = auto()
    PAID = auto()
    SHIPPED = auto()
    def next(self):
        order = list(Status)
        return order[min(order.index(self) + 1, len(order) - 1)]
s = Status.NEW
print(s, s.name, s.value, s.next(), Status(2), Status["SHIPPED"])
print([m.name for m in Status], s is Status.NEW)
```

**Output:**

```text
Status.NEW NEW 1 Status.PAID Status.PAID Status.SHIPPED
['NEW', 'PAID', 'SHIPPED'] True
```

**Java equivalent:**

```java
enum Status { // Java enum with a method
    NEW, PAID, SHIPPED; // the constants
    Status next() { return values()[Math.min(ordinal() + 1, values().length - 1)]; } // like Python next()
} // end Status
```

## 15. __slots__, NamedTuple and memory
> **In one line:** __slots__ fixes the attribute names and saves memory per object; NamedTuple is an immutable tuple with field names.
>
> **Picture:** assigned seating (slots) versus a room where anyone can bring any chair.

A normal object stores attributes in a per-object dict. `__slots__` removes it: smaller objects and no accidental new attributes, useful when you create millions of objects. `typing.NamedTuple` gives a lightweight immutable record that also unpacks like a tuple.

**Python:**

```python
import sys
from typing import NamedTuple
class P:
    def __init__(self, x, y): self.x, self.y = x, y
class S:
    __slots__ = ("x", "y")
    def __init__(self, x, y): self.x, self.y = x, y
print(hasattr(P(1, 2), "__dict__"), hasattr(S(1, 2), "__dict__"))
try:
    S(1, 2).z = 3
except AttributeError as e:
    print("AttributeError:", e)
class Pt(NamedTuple):
    x: int
    y: int = 0
p = Pt(3)
x, y = p
print(p, p.x, x + y, p._replace(y=5))
```

**Output:**

```text
True False
AttributeError: 'S' object has no attribute 'z' and no __dict__ for setting new attributes
Pt(x=3, y=0) 3 3 Pt(x=3, y=5)
```

**Java equivalent:**

```java
record Pt(int x, int y) { // records have fixed fields, like __slots__
    Pt(int x) { this(x, 0); } // a default for y
} // end Pt
```

## 16. __call__: objects that act like functions
> **In one line:** defining __call__ lets an instance be called with parentheses, a stateful function.
>
> **Picture:** a vending machine: you "call" it with a coin, and it remembers its stock between customers.

Java uses a functional interface implemented by a class to get the same effect. In Python, any callable works where a function is expected: `sorted(key=obj)`, `map(obj, xs)`.

**Python:**

```python
class RateLimiter:
    def __init__(self, limit):
        self.limit, self.used = limit, 0
    def __call__(self, request):
        self.used += 1
        return "ok" if self.used <= self.limit else "429"
allow = RateLimiter(2)
print([allow(r) for r in "abc"], callable(allow))
```

**Output:**

```text
['ok', 'ok', '429'] True
```

**Java equivalent:**

```java
class RateLimiter implements Function<String, String> { // a functional interface
    final int limit; int used; // state between calls
    RateLimiter(int limit) { this.limit = limit; } // constructor
    public String apply(String request) { used++; return used <= limit ? "ok" : "429"; } // the call
} // end RateLimiter
```

## 17. Inside CPython: how obj.attr is looked up
> **In one line:** reading obj.attr checks data descriptors on the class (like properties) first, then the instance __dict__, then other class attributes along the MRO, then __getattr__; knowing this explains properties, methods and shadowing.
>
> **Picture:** asking for a document: first the official registry (properties), then your own drawer, then the family archive, then the help desk.

`type(obj).__getattribute__` implements this order. A *data descriptor* is a class attribute with `__set__` or `__delete__` (`property` is one), so it wins over the instance dict; a plain function is a non-data descriptor, so an instance attribute with the same name hides it. The simulation below follows the same order and checks itself against the real `getattr`.

| Step | Where | Example |
|---|---|---|
| 1 | data descriptor in the class or a base (MRO order) | `@property` |
| 2 | the instance `__dict__` | `self.x = 1` |
| 3 | non-data descriptor or plain class attribute (MRO order) | methods, class constants |
| 4 | `__getattr__`, if defined | fallbacks and proxies |
| cost | O(depth of the MRO) without caching | CPython caches type lookups, so in practice O(1) |

**Python:**

```python
def lookup(obj, name):
    cls_attr = None
    for klass in type(obj).__mro__:
        if name in vars(klass):
            cls_attr = vars(klass)[name]
            break
    if cls_attr is not None and hasattr(type(cls_attr), "__set__"):
        return "data descriptor", cls_attr.__get__(obj, type(obj))
    if name in vars(obj):
        return "instance dict", vars(obj)[name]
    if cls_attr is not None:
        if hasattr(type(cls_attr), "__get__"):
            return "class (method)", cls_attr.__get__(obj, type(obj))
        return "class attribute", cls_attr
    if hasattr(type(obj), "__getattr__"):
        return "__getattr__", type(obj).__getattr__(obj, name)
    raise AttributeError(name)
class Base:
    kind = "base"
    def hello(self): return "hello"
class User(Base):
    @property
    def name(self): return "from property"
    def __getattr__(self, name): return f"fallback for {name}"
u = User()
u.__dict__["name"] = "from instance"
u.__dict__["hello"] = "instance hides the method"
for attr in ("name", "hello", "kind", "missing"):
    where, value = lookup(u, attr)
    print(f"{attr:8} {where:16} {value!r:28} {value == getattr(u, attr)}")
```

**Output:**

```text
name     data descriptor  'from property'              True
hello    instance dict    'instance hides the method'  True
kind     class attribute  'base'                       True
missing  __getattr__      'fallback for missing'       True
```

**Java equivalent:**

```java
static class Base { String kind = "base"; String hello() { return "hello"; } } // fields and methods are resolved by the compiler and the vtable
static class User extends Base { String name() { return "from method"; } } // no instance dict, no __getattr__ fallback
static void demo() { User u = new User(); System.out.println(u.kind + " " + u.hello() + " " + u.name()); } // base hello from method
```

## 18. Inside CPython: the MRO is a C3 linearisation
> **In one line:** with multiple inheritance, Python orders the classes so every class comes before its bases and the order of bases in each class statement is kept; super() follows that list, not just the direct parent.
>
> **Picture:** merging several family trees into one queue where children always stand before their parents.

Java avoids the question with single inheritance of classes (interfaces with default methods have their own conflict rules). Python computes the order with the C3 algorithm: merge the linearisations of the bases plus the list of bases, repeatedly taking the first head that does not appear in the tail of any other list. The code implements C3 and compares it with `__mro__`.

**Python:**

```python
def c3(cls, bases_of):
    bases = bases_of[cls]
    seqs = [c3(b, bases_of) for b in bases] + [list(bases)]
    out = [cls]
    while any(seqs):
        for seq in seqs:
            head = seq[0] if seq else None
            if head and not any(head in s[1:] for s in seqs):
                break
        else:
            raise TypeError("no consistent order")
        out.append(head)
        seqs = [[c for c in s if c != head] for s in seqs]
    return out
class A: pass
class B(A): pass
class C(A): pass
class D(B, C): pass
bases_of = {"D": ["B", "C"], "B": ["A"], "C": ["A"], "A": []}
print(c3("D", bases_of))
print([k.__name__ for k in D.__mro__])
class Log:
    def save(self): return ["Log"]
class Audit(Log):
    def save(self): return ["Audit"] + super().save()
class Cache(Log):
    def save(self): return ["Cache"] + super().save()
class Repo(Audit, Cache):
    def save(self): return ["Repo"] + super().save()
print(Repo().save())
```

**Output:**

```text
['D', 'B', 'C', 'A']
['D', 'B', 'C', 'A', 'object']
['Repo', 'Audit', 'Cache', 'Log']
```

**Java equivalent:**

```java
interface Audit { default String save() { return "Audit"; } } // two defaults with the same signature
interface Cache { default String save() { return "Cache"; } } // a conflict
static class Repo implements Audit, Cache { public String save() { return Audit.super.save() + "+" + Cache.super.save(); } } // Java forces you to resolve it by hand
```

Note the last line: `super()` in `Audit` called `Cache`, a class `Audit` does not inherit from. `super()` means "the next class in the MRO of the object", which is what makes cooperative multiple inheritance (mixins) work.

## 19. Dry runs: equality in a set, a property setter and dataclass ordering
> **In one line:** three traces of what the special methods actually do.
>
> **Picture:** watching the gears of a clock through a glass back.

**Dry run 1: adding objects with __eq__ and __hash__ to a set**

A set calls `__hash__` to find a slot and `__eq__` only when the hashes match.

| event | hash computed (repeatable) | equal? | set size |
|---|---|---|---|
| hash P(1,2) | True | - | - |
| add P(1,2) | - | - | size 1 |
| hash P(3,4) | True | - | - |
| add P(3,4) | - | - | size 2 |
| hash P(1,2) | True | - | - |
| eq P(1,2) vs P(1,2) | - | True | - |
| add P(1,2) | - | - | size 2 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
class P:
    def __init__(self, x, y): self.x, self.y = x, y
    def __hash__(self):
        print(f"hash P({self.x},{self.y}) ; {hash((self.x, self.y)) == hash((self.x, self.y))} ; - ; -")
        return hash((self.x, self.y))
    def __eq__(self, o):
        print(f"eq P({self.x},{self.y}) vs P({o.x},{o.y}) ; - ; {(self.x, self.y) == (o.x, o.y)} ; -")
        return (self.x, self.y) == (o.x, o.y)
s = set()
for p in (P(1, 2), P(3, 4), P(1, 2)):
    s.add(p)
    print(f"add P({p.x},{p.y}) ; - ; - ; size {len(s)}")
```

**Output:**

```text
hash P(1,2) ; True ; - ; -
add P(1,2) ; - ; - ; size 1
hash P(3,4) ; True ; - ; -
add P(3,4) ; - ; - ; size 2
hash P(1,2) ; True ; - ; -
eq P(1,2) vs P(1,2) ; - ; True ; -
add P(1,2) ; - ; - ; size 2
```

**Dry run 2: a property setter that validates**

Assignment to `t.celsius` calls the setter; reading calls the getter; the value lives in `_c`.

| statement | what happens | _c afterwards |
|---|---|---|
| t.celsius = 25 | setter accepts | 25 |
| t.celsius = -300 | ValueError: below absolute zero | 25 |
| t.celsius = 100 | setter accepts | 100 |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
class Temp:
    def __init__(self): self._c = 0
    @property
    def celsius(self): return self._c
    @celsius.setter
    def celsius(self, v):
        if v < -273.15:
            raise ValueError("below absolute zero")
        self._c = v
t = Temp()
for v in (25, -300, 100):
    try:
        t.celsius = v
        print(f"t.celsius = {v} ; setter accepts ; {t._c}")
    except ValueError as e:
        print(f"t.celsius = {v} ; ValueError: {e} ; {t._c}")
```

**Output:**

```text
t.celsius = 25 ; setter accepts ; 25
t.celsius = -300 ; ValueError: below absolute zero ; 25
t.celsius = 100 ; setter accepts ; 100
```

**Dry run 3: sorting dataclasses with order=True**

`order=True` generates `__lt__` that compares fields as a tuple, in declaration order.

| comparison | as tuples | result |
|---|---|---|
| Version(major=1, minor=10, patch=0) < Version(major=1, minor=2, patch=3) | (1, 10, 0) < (1, 2, 3) | False |
| Version(major=1, minor=2, patch=3) < Version(major=0, minor=9, patch=9) | (1, 2, 3) < (0, 9, 9) | False |
| sorted | [(0, 9, 9), (1, 2, 3), (1, 10, 0)] | - |

Check it in Python (the table above is this program's printed trace, laid out as columns):

```python
from dataclasses import dataclass
@dataclass(order=True)
class Version:
    major: int
    minor: int
    patch: int
vs = [Version(1, 10, 0), Version(1, 2, 3), Version(0, 9, 9)]
for a, b in [(vs[0], vs[1]), (vs[1], vs[2])]:
    print(f"{a} < {b} ; {(a.major, a.minor, a.patch)} < {(b.major, b.minor, b.patch)} ; {a < b}")
print(f"sorted ; {[(v.major, v.minor, v.patch) for v in sorted(vs)]} ; -")
```

**Output:**

```text
Version(major=1, minor=10, patch=0) < Version(major=1, minor=2, patch=3) ; (1, 10, 0) < (1, 2, 3) ; False
Version(major=1, minor=2, patch=3) < Version(major=0, minor=9, patch=9) ; (1, 2, 3) < (0, 9, 9) ; False
sorted ; [(0, 9, 9), (1, 2, 3), (1, 10, 0)] ; -
```

```java
record Version(int major, int minor, int patch) implements Comparable<Version> { // a record with explicit ordering
    public int compareTo(Version o) { return Comparator.comparingInt(Version::major).thenComparingInt(Version::minor).thenComparingInt(Version::patch).compare(this, o); } // field by field
}
```

## 20. More corners of classes
> **In one line:** eight behaviours of Python objects that Java does not have.
>
> **Picture:** the secret drawers in an old desk.

**Defining __eq__ removes the default __hash__**

A class with `__eq__` but no `__hash__` becomes unhashable, which protects you from the Java bug of overriding `equals` without `hashCode`.

```python
class Money:
    def __init__(self, cents): self.cents = cents
    def __eq__(self, o): return self.cents == o.cents
print(Money.__hash__)
try:
    {Money(5)}
except TypeError as e:
    print("TypeError:", e)
```

**Output:**

```text
None
TypeError: unhashable type: 'Money'
```

**Class attributes that are mutable are shared**

A list defined in the class body is one list for all instances (like a `static` field).

```python
class Cart:
    items = []
    def add(self, x): self.items.append(x)
a, b = Cart(), Cart()
a.add("apple")
print(b.items)
```

**Output:**

```text
['apple']
```

**Instances can grow new attributes unless __slots__ is used**

Typos create new attributes silently.

```python
class Point:
    def __init__(self): self.x = 0
p = Point(); p.y = 5
print(vars(p))
class Slim:
    __slots__ = ("x",)
s = Slim()
try:
    s.y = 1
except AttributeError as e:
    print("AttributeError:", e)
```

**Output:**

```text
{'x': 0, 'y': 5}
AttributeError: 'Slim' object has no attribute 'y' and no __dict__ for setting new attributes
```

**isinstance respects inheritance and abstract base classes**

Prefer it to `type(x) == C`.

```python
from collections.abc import Sequence
print(isinstance(True, int), isinstance([], Sequence), isinstance("s", Sequence), type(True) == int)
```

**Output:**

```text
True True True False
```

**Bound methods remember their instance**

`obj.method` is a new object holding the function and the instance, like a Java method reference `obj::method`.

```python
class A:
    def hi(self): return id(self)
a = A()
m = a.hi
print(m() == id(a), m.__self__ is a, A.hi(a) == m())
```

**Output:**

```text
True True True
```

**__init__ does not create the object; __new__ does**

Immutable types such as tuple subclasses customise `__new__`.

```python
class Upper(str):
    def __new__(cls, s): return super().__new__(cls, s.upper())
print(Upper("abc"), isinstance(Upper("x"), str))
```

**Output:**

```text
ABC True
```

**dataclass field defaults must not be mutable**

Use `field(default_factory=list)`; dataclasses raise an error for `[]`.

```python
from dataclasses import dataclass, field
try:
    @dataclass
    class Bad:
        tags: list = []
except ValueError as e:
    print("ValueError:", e)
@dataclass
class Good:
    tags: list = field(default_factory=list)
print(Good(), Good().tags is not Good().tags)
```

**Output:**

```text
ValueError: mutable default <class 'list'> for field tags is not allowed: use default_factory
Good(tags=[]) True
```

**Enum members are singletons compared with is**

And iteration follows definition order.

```python
from enum import Enum
class Status(Enum):
    NEW = 1
    DONE = 2
print(Status(1) is Status.NEW, [s.name for s in Status], Status["DONE"].value)
```

**Output:**

```text
True ['NEW', 'DONE'] 2
```

**Java equivalent of the equals and hashCode rule:**

```java
record Money(long cents) {} // records generate matching equals and hashCode, so this is always safe
System.out.println(new HashSet<>(List.of(new Money(5), new Money(5))).size()); // 1
```

## 21. Java habits that bite with classes
> **In one line:** the habits that make Python classes long and fragile.
>
> **Picture:** packing a winter coat for a beach holiday.

| Java habit | Python surprise | Do this instead |
|---|---|---|
| getX and setX for every field | noise; nobody calls them | public attribute, @property later |
| private fields | no enforcement | leading underscore by convention |
| field defaults in the class body | class attributes are shared | set instance values in __init__ |
| equals without hashCode | Python makes the class unhashable | define __hash__ or use frozen dataclass |
| toString | print shows <object at 0x...> | define __repr__ |
| implements Comparable | works, but heavy | key= functions or order=True |
| forgetting this. | forgetting self. creates a local | always write self.x |
| @Override catches typos | a typo creates a new method | tests, or typing.override with a type checker |
| new keyword | NameError or SyntaxError | call the class: User() |
| records with a list field | dataclass list default is rejected | field(default_factory=list) |
| interfaces for everything | duck typing is the norm | Protocol when you want type checks |
| deep inheritance trees | MRO surprises | composition, small mixins |

## 22. Scenarios: which class feature?
> **In one line:** twenty situations.
>
> **Picture:** choosing the right tool from a workshop wall.

| # | Situation | Python answer | Java equivalent |
|---|---|---|---|
| 1 | A value object used as a dict key | @dataclass(frozen=True) | record |
| 2 | Validate a field on every assignment | @property with a setter | setter method with a check |
| 3 | Alternative constructor from a string | @classmethod from_string | static factory |
| 4 | Sort objects by several fields | key=lambda o: (o.a, -o.b) | Comparator.comparing().thenComparing() |
| 5 | Readable debug output | __repr__ | toString |
| 6 | A 2D vector with + and * | __add__ and __mul__ | plus() and times() methods |
| 7 | A custom collection used in for loops | __iter__ and __len__ | implements Iterable |
| 8 | Force subclasses to implement a method | ABC with @abstractmethod | abstract method |
| 9 | Accept anything with a read() method | duck typing, or a Protocol | an interface the caller must implement |
| 10 | Fixed set of states | Enum | enum |
| 11 | Millions of small objects | __slots__ or NamedTuple | records or primitive arrays |
| 12 | A function that remembers state | class with __call__ or a closure | class implementing Function |
| 13 | Objects with __eq__ cannot be put in a set | add __hash__ over the same fields, or use a frozen dataclass | forgetting hashCode |
| 14 | All carts share the same items | create the list in __init__ | static fields by mistake |
| 15 | A typo like user.emial = x silently creates a field | __slots__ or a frozen dataclass | the compiler catches it |
| 16 | Diamond inheritance calls a base method twice | use super() everywhere (cooperative inheritance) | single inheritance only |
| 17 | A property returns stale data | compute in the getter or use functools.cached_property deliberately | caching in a field |
| 18 | An instance attribute hides a method | rename the attribute; methods live on the class | methods and fields in separate namespaces |
| 19 | Versions sort wrongly as strings | a dataclass with order=True and int fields | Comparable on a record |
| 20 | Need many tiny objects with low memory | __slots__ or NamedTuple | primitive arrays |

## 23. Interview questions on today
> **In one line:** object questions in Python interviews.
>
> **Picture:** a quick inspection of the blueprints.

**Q1. What is self?**

<details><summary>Answer</summary>

The instance, passed explicitly as the first parameter of every instance method; Java passes this implicitly.

</details>

**Q2. Does Python have private members?**

<details><summary>Answer</summary>

No; a single underscore is a convention and a double underscore triggers name mangling, which avoids clashes but is not security.

</details>

**Q3. What happens if you define __eq__ but not __hash__?**

<details><summary>Answer</summary>

Python sets __hash__ to None, so instances cannot go in sets or be dict keys. Define __hash__ from the same fields or use a frozen dataclass.

</details>

**Q4. Difference between __repr__ and __str__?**

<details><summary>Answer</summary>

__repr__ is the unambiguous developer view, used by containers and the console; __str__ is the user view used by print; str falls back to repr.

</details>

**Q5. classmethod versus staticmethod?**

<details><summary>Answer</summary>

A classmethod receives the class and suits factories that work for subclasses; a staticmethod receives nothing and is just a namespaced function.

</details>

**Q6. What is the MRO?**

<details><summary>Answer</summary>

The method resolution order, a linearisation of the class hierarchy (C3) that decides which parent method is used in multiple inheritance; see Class.__mro__.

</details>

**Q7. Dataclass versus Java record?**

<details><summary>Answer</summary>

Both generate constructor, equality and text form. A dataclass is mutable unless frozen=True, can have defaults, can exclude fields from comparison, and can add ordering with order=True.

</details>

**Q8. Why is a mutable class attribute dangerous?**

<details><summary>Answer</summary>

It is shared by every instance, so appending through one object changes it for all, like a static list.

</details>

## 24. What to practise next
> **In one line:** solve the Day 4 set, then move to errors and files.
>
> **Picture:** build one small model of each part before building the house.

Practice set: [Day 4 practice problems](day-04-practice-problems.md). Previous: [Day 3](day-03-functions-and-comprehensions.md). Next: [Day 5: errors, files and context managers](day-05-errors-files-context-managers.md). Track index: [INDEX](INDEX.md).
