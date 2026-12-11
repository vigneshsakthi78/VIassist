# Day 4: UML and Modelling Relationships

**Goal:** read and draw the three UML diagrams used in LLD rounds (class, sequence, state), and, most importantly, pick the right relationship between two classes (association, aggregation, composition, dependency, inheritance, realization) with the right multiplicity, then turn each one into correct Java.

**Run today's program:** `java SchoolUmlModel.java` on JDK 21. Diagrams are written in mermaid, which GitHub and most markdown viewers draw for you.

---

## 1. Words you need today
> **In one line:** the UML vocabulary in everyday words.
>
> **Picture:** the legend in the corner of a map that explains each symbol.

| Word | Meaning |
|---|---|
| UML | Unified Modeling Language: standard pictures for software designs |
| class diagram | boxes (classes with fields and methods) joined by arrows (relationships) |
| sequence diagram | who calls whom, in time order, for one use case |
| state diagram | the states of one object and the events that move it between them |
| association | "knows about": one class keeps a reference to another (`Student` — `Course`) |
| aggregation | a weak "has-a": the parts can live without the whole (`Department` o— `Teacher`) |
| composition | a strong "owns": the parts are created by and die with the whole (`School` *— `Classroom`) |
| dependency | "uses for a moment": a parameter or local variable, no field (`ReportCard` ..> `Student`) |
| generalization | inheritance, "is-a" (`Teacher` extends `Person`) |
| realization | implementing an interface (`Teacher` implements `Payable`) |
| multiplicity | how many objects take part: `1`, `0..1`, `0..*`, `1..*`, `0..3` |
| navigability | which side can reach the other; an arrowhead shows the direction |
| association class | a class that holds data about a link itself, like the grade in `Enrollment` |
| visibility | `+` public, `-` private, `#` protected, `~` package |

## 2. The six relationships, strongest to weakest
> **In one line:** choose by asking "is it a kind of?", "does it own and create it?", "does it keep it?", or "does it only use it?".
>
> **Picture:** family ties: being your parent's child (inheritance), your own heart (composition), your football team (aggregation), a friend's phone number (association), a taxi you take once (dependency).

| Relationship | Question that picks it | Mermaid | Java shape |
|---|---|---|---|
| generalization | "Is a Teacher a kind of Person?" | `Person <\|-- Teacher` | `class Teacher extends Person` |
| realization | "Does Teacher promise the Payable contract?" | `Payable <\|.. Teacher` | `implements Payable` |
| composition | "Is the Classroom created by the School and gone when the School goes?" | `School *-- Classroom` | owner creates the part; part's constructor is private; owner's `close()` ends parts |
| aggregation | "Does the Department group Teachers that exist on their own?" | `Department o-- Teacher` | field holds objects created elsewhere; removing the whole leaves the parts |
| association | "Does a Student keep track of Courses?" | `Student --> Course` | a field (or a link object) |
| dependency | "Does ReportCard only use a Student inside a method?" | `ReportCard ..> Student` | parameter or local variable only |

## 3. The class diagram for today's program
> **In one line:** every relationship from the table appears once in a small school model.
>
> **Picture:** a family tree poster with every kind of line in its legend.

```mermaid
classDiagram
    class Person {
        <<abstract>>
        +String name
        +role() String
    }
    class Payable {
        <<interface>>
        +monthlyPaise() long
    }
    class Teacher {
        +long salary
        +Department department
    }
    class Student
    class Course {
        +String code
        +int capacity
    }
    class Enrollment {
        +Integer grade
    }
    class Department {
        +hire(Teacher)
        +dissolve()
    }
    class School {
        -List~Classroom~ rooms
        +addClassroom(label) Classroom
        +close()
    }
    class Classroom {
        +String label
        +boolean open
    }
    class Registrar {
        +enroll(Student, Course) Enrollment
        +drop(Student, Course) boolean
    }
    class ReportCard {
        +print(Student)$ String
    }
    Person <|-- Teacher
    Person <|-- Student
    Payable <|.. Teacher
    School "1" *-- "1..*" Classroom : owns
    Department "0..1" o-- "0..*" Teacher : groups
    Student "1" -- "0..3" Enrollment
    Course "1" -- "0..capacity" Enrollment
    Registrar ..> Enrollment : creates
    ReportCard ..> Student : uses
```

Reading tips: the filled diamond (`*--`) sits on the **owner**; the hollow diamond (`o--`) sits on the **group**; the hollow triangle points to the **parent**; dashed lines mean "weaker" (realization, dependency); `$` marks a static method.

## 4. Composition in Java: owner creates, owner ends
> **In one line:** make the part impossible to create without its owner, and end the parts when the owner ends.
>
> **Picture:** the rooms of a house: demolish the house and the rooms are gone too.

- `Classroom`'s constructor is `private`; only `School.addClassroom` (a nested-class neighbour) can call it.
- `Classroom.school` is `final`: exactly one owner, fixed for life (multiplicity `1`).
- `School.classrooms()` returns `List.copyOf(...)`: callers cannot add or remove parts behind the owner's back.
- `School.close()` marks parts closed and forgets them. In Java the garbage collector frees memory, so "dies with" means "no longer usable or reachable through the domain".
- Other examples: `Order *-- OrderLine`, `Board *-- Cell`, `Elevator *-- Door`, `ParkingFloor *-- ParkingSpot`.

## 5. Aggregation in Java: a group of independent things
> **In one line:** the whole holds references to parts made elsewhere; the parts survive when the whole goes.
>
> **Picture:** a football team: when the team is dissolved, the players still exist and can join another team.

- `Teacher` objects are created outside `Department` and passed to `hire`.
- Multiplicity `0..1` on the department side: `hire` first removes the teacher from the old department, then links both ends.
- `dissolve()` sets each teacher's `department` to `null` and clears the set; teachers stay alive.
- Many interviewers treat aggregation as "just association". Say: "I model it as aggregation because the parts' lifecycle is independent."

## 6. Association, both directions, and keeping them in sync
> **In one line:** if both sides keep a reference, change them in exactly one method so they can never disagree.
>
> **Picture:** two friends who both write the friendship in their diaries, always at the same moment.

- Student ↔ Course is many-to-many, and the link carries data (a grade), so it becomes an **association class** `Enrollment` stored on both sides.
- `Registrar.enroll` and `drop` are the only methods that touch both lists; the "one side only" mutants show what goes wrong otherwise.
- Prefer **one direction** when you can: fewer links to keep in sync. Add the reverse direction only when a use case needs it (for example "list a course's students").
- In databases, a many-to-many association becomes a join table (`enrollment(student_id, course_id, grade)`).

## 7. Multiplicity: turning numbers into checks
> **In one line:** every multiplicity on the diagram is a rule your code must enforce and test.
>
> **Picture:** a lift sign "max 8 persons": a number that the lift actually enforces.

| Multiplicity | Where | Enforced by |
|---|---|---|
| `1` | Classroom → School | `final` field set in the constructor |
| `0..1` | Teacher → Department | `hire` leaves the old department; `dissolve` sets `null` |
| `0..capacity` | Course → Enrollment | `enroll` throws "is full" |
| `0..3` | Student → Enrollment | `enroll` throws "has 3 courses" |
| no duplicates | Student–Course pair | `enroll` throws "already enrolled" |

## 8. Dependency, generalization and realization in Java
> **In one line:** a parameter is a dependency, `extends` is generalization, `implements` is realization.
>
> **Picture:** borrowing a ladder (dependency), inheriting your family name (generalization), signing a contract (realization).

- **Dependency:** `ReportCard.print(Student s)` has no `Student` field; the dashed arrow tells readers "changes to Student may affect ReportCard, but it does not hold one".
- **Generalization:** `Person` is abstract with `role()`; `List<Person>` holds both kinds and `toString()` calls the right `role()`.
- **Realization:** `Payable` lets payroll sum any payable thing without knowing it is a `Teacher`. A future `Contractor implements Payable` does not need to be a `Person`.

## 9. Sequence diagram for one use case
> **In one line:** show the order of calls for "a student enrols in a course".
>
> **Picture:** a comic strip, one panel per message.

```mermaid
sequenceDiagram
    actor Admin
    participant R as Registrar
    participant S as Student
    participant C as Course
    Admin->>R: enroll(asha, CS101)
    R->>S: find existing link?
    S-->>R: none
    R->>C: enrollments.size() < capacity?
    C-->>R: yes
    R->>R: new Enrollment(asha, CS101)
    R->>S: enrollments.add(e)
    R->>C: enrollments.add(e)
    R-->>Admin: e (grade = null)
```

Use a sequence diagram when the interviewer asks "walk me through what happens when..." or when several objects cooperate on one request (booking, payment, elevator call).

## 10. State diagram for one object
> **In one line:** draw the states and allowed moves; anything not drawn is forbidden.
>
> **Picture:** a board game track with arrows showing where you may move.

```mermaid
stateDiagram-v2
    [*] --> Placed
    Placed --> Preparing : advance
    Placed --> Cancelled : cancel
    Preparing --> Ready : advance
    Ready --> Delivered : advance
    Delivered --> [*]
    Cancelled --> [*]
```

This is the coffee order from Day 3. Each arrow becomes an allowed transition; each missing arrow (Preparing → Cancelled) becomes a test that the move throws.

## 11. The full program: a school model
> **In one line:** every relationship coded once, with 13 tests (one per rule) and 6 mutants that break one relationship each.
>
> **Picture:** a working model railway where every signal type appears once.

```java
import java.util.*;                                            // List, Map, Set, Optional
import java.util.function.*;                                   // Predicate

public class SchoolUmlModel {                                  // Day 4: every UML relationship as real Java code
    // ---------- generalization (inheritance) and realization (interface) ----------
    static abstract class Person {                             // generalization: Student and Teacher are Persons
        final String name;                                     // shared field
        Person(String name) { this.name = name; }              // constructor
        abstract String role();                                // each subclass answers differently
        public String toString() { return role() + " " + name; } // e.g. "teacher Meena"
    }
    interface Payable { long monthlyPaise(); }                 // realization: a contract, no state

    static class Teacher extends Person implements Payable {   // inherits Person, realizes Payable
        final long salary;                                     // paise per month
        Department department;                                 // aggregation, 0..1: may have no department
        Teacher(String name, long salary) { super(name); this.salary = salary; } // constructor
        String role() { return "teacher"; }                    // polymorphic answer
        public long monthlyPaise() { return salary; }          // Payable
    }

    static class Student extends Person {                      // inherits Person
        final List<Enrollment> enrollments = new ArrayList<>(); // association (via association class), student side
        Student(String name) { super(name); }                  // constructor
        String role() { return "student"; }                    // polymorphic answer
    }

    // ---------- association with an association class: Student *..* Course ----------
    static class Course {                                      // a course with a capacity (multiplicity 0..capacity)
        final String code;                                     // e.g. "CS101"
        final int capacity;                                    // max students
        final List<Enrollment> enrollments = new ArrayList<>(); // association, course side
        Course(String code, int capacity) { this.code = code; this.capacity = capacity; } // constructor
    }
    static class Enrollment {                                  // association class: data that belongs to the link itself
        final Student student;                                 // one end
        final Course course;                                   // other end
        Integer grade;                                         // null until graded
        Enrollment(Student s, Course c) { student = s; course = c; } // the link
    }

    static class Registrar {                                   // the ONE place that changes both ends, keeping them in sync
        static final int MAX_COURSES = 3;                      // multiplicity: a student takes 0..3 courses
        Optional<Enrollment> find(Student s, Course c) {       // existing link?
            return s.enrollments.stream().filter(e -> e.course == c).findFirst(); // search the student side
        }
        Enrollment enroll(Student s, Course c) {               // create the link on both sides
            if (find(s, c).isPresent()) throw new IllegalStateException("already enrolled"); // no duplicate links
            if (c.enrollments.size() >= c.capacity) throw new IllegalStateException(c.code + " is full"); // course multiplicity
            if (s.enrollments.size() >= MAX_COURSES) throw new IllegalStateException(s.name + " has " + MAX_COURSES + " courses"); // student multiplicity
            Enrollment e = new Enrollment(s, c);               // the association object
            s.enrollments.add(e);                              // student side
            c.enrollments.add(e);                              // course side
            return e;                                          // caller may grade it
        }
        boolean drop(Student s, Course c) {                    // remove the link from both sides
            Optional<Enrollment> e = find(s, c);               // look it up
            e.ifPresent(x -> { s.enrollments.remove(x); c.enrollments.remove(x); }); // both ends
            return e.isPresent();                              // true when something was dropped
        }
    }

    // ---------- aggregation: Department o-- Teacher (teachers outlive departments) ----------
    static class Department {                                  // groups teachers it does not own
        final String name;                                     // e.g. "Maths"
        final Set<Teacher> teachers = new LinkedHashSet<>();   // aggregation, 0..*
        Department(String name) { this.name = name; }          // constructor
        void hire(Teacher t) {                                 // move a teacher here (0..1 department per teacher)
            if (t.department != null) t.department.teachers.remove(t); // leave the old department
            teachers.add(t);                                   // join this one
            t.department = this;                               // keep both ends in sync
        }
        void dissolve() {                                      // department closes; teachers stay employed
            for (Teacher t : teachers) t.department = null;    // they now have no department
            teachers.clear();                                  // the group is gone
        }
    }

    // ---------- composition: School *-- Classroom (classrooms die with the school) ----------
    static class School {                                      // owns its classrooms
        final String name;                                     // school name
        private final List<Classroom> rooms = new ArrayList<>(); // composition, 1..* in a real school
        School(String name) { this.name = name; }              // constructor
        Classroom addClassroom(String label) {                 // the only way to create a Classroom
            Classroom c = new Classroom(this, label);          // created by its owner
            rooms.add(c);                                      // owned
            return c;                                          // a handle for callers
        }
        List<Classroom> classrooms() { return List.copyOf(rooms); } // read-only copy
        void close() {                                         // the whole goes, so the parts go
            for (Classroom c : rooms) c.open = false;          // parts are dead
            rooms.clear();                                     // and forgotten
        }
    }
    static class Classroom {                                   // a part that cannot exist without its School
        final School school;                                   // exactly 1 owner, fixed for life
        final String label;                                    // e.g. "1A"
        boolean open = true;                                   // false once the school closes
        private Classroom(School school, String label) { this.school = school; this.label = label; } // private: only School creates it
    }

    // ---------- dependency: ReportCard only USES Student in a method ----------
    static class ReportCard {                                  // no field of type Student: a dashed "uses" arrow
        static String print(Student s) {                       // parameter dependency
            OptionalDouble avg = s.enrollments.stream().filter(e -> e.grade != null).mapToInt(e -> e.grade).average(); // graded only
            return s.name + ": " + s.enrollments.size() + " course(s), average " + (avg.isPresent() ? String.format("%.1f", avg.getAsDouble()) : "n/a"); // one line
        }
    }

    // ---------- kit and mutants ----------
    static class Kit {                                         // real parts
        Registrar registrar() { return new Registrar(); }      // association manager
        Department department(String n) { return new Department(n); } // aggregation
        School school(String n) { return new School(n); }      // composition
    }
    static class OneSidedEnroll extends Kit {                  // bug: link stored only on the course side
        @Override Registrar registrar() { return new Registrar() { @Override Enrollment enroll(Student s, Course c) { Enrollment e = new Enrollment(s, c); c.enrollments.add(e); return e; } }; } // student side missing
    }
    static class NoCapacity extends Kit {                      // bug: course multiplicity ignored
        @Override Registrar registrar() { return new Registrar() { @Override Enrollment enroll(Student s, Course c) { Enrollment e = new Enrollment(s, c); s.enrollments.add(e); c.enrollments.add(e); return e; } }; } // no checks at all
    }
    static class DropOneSide extends Kit {                     // bug: drop forgets the course side
        @Override Registrar registrar() { return new Registrar() { @Override boolean drop(Student s, Course c) { return find(s, c).map(x -> s.enrollments.remove(x)).orElse(false); } }; } // course still lists the student
    }
    static class MoveKeepsOld extends Kit {                    // bug: teacher ends up in two departments
        @Override Department department(String n) { return new Department(n) { @Override void hire(Teacher t) { teachers.add(t); t.department = this; } }; } // old department not updated
    }
    static class CloseKeepsRooms extends Kit {                 // bug: composition broken, parts outlive the whole
        @Override School school(String n) { return new School(n) { @Override void close() { } }; } // nothing dies
    }
    static class DissolveFiresTeachers extends Kit {           // bug: aggregation treated like composition
        @Override Department department(String n) { return new Department(n) { @Override void dissolve() { for (Teacher t : teachers) t.department = this; teachers.clear(); } }; } // teachers keep a dead department
    }

    // ---------- test driver ----------
    static final Map<String, Predicate<Kit>> TESTS = new LinkedHashMap<>(); // name -> test
    static boolean throwsIt(Runnable r) { try { r.run(); return false; } catch (RuntimeException e) { return true; } } // helper
    static {                                                   // one test per relationship rule
        TESTS.put("composition: part knows its one owner", k -> { School s = k.school("Green"); return s.addClassroom("1A").school == s && s.classrooms().size() == 1; }); // 1 owner
        TESTS.put("composition: closing the whole ends the parts", k -> { School s = k.school("Green"); Classroom c = s.addClassroom("1A"); s.close(); return !c.open && s.classrooms().isEmpty(); }); // lifecycle
        TESTS.put("aggregation: parts outlive the whole", k -> { Department d = k.department("Maths"); Teacher t = new Teacher("Meena", 1); d.hire(t); d.dissolve(); return t.department == null && d.teachers.isEmpty(); }); // teacher survives
        TESTS.put("aggregation 0..1: moving leaves the old group", k -> { Department a = k.department("Maths"), b = k.department("Physics"); Teacher t = new Teacher("Meena", 1); a.hire(t); b.hire(t); return !a.teachers.contains(t) && b.teachers.contains(t) && t.department == b; }); // one department
        TESTS.put("association: enroll links both ends", k -> { Student s = new Student("Asha"); Course c = new Course("CS101", 2); k.registrar().enroll(s, c); return s.enrollments.size() == 1 && c.enrollments.size() == 1; }); // both sides
        TESTS.put("association: drop unlinks both ends", k -> { Student s = new Student("Asha"); Course c = new Course("CS101", 2); Registrar r = k.registrar(); r.enroll(s, c); return r.drop(s, c) && s.enrollments.isEmpty() && c.enrollments.isEmpty(); }); // both sides
        TESTS.put("multiplicity: course capacity enforced", k -> { Course c = new Course("CS101", 1); Registrar r = k.registrar(); r.enroll(new Student("A"), c); return throwsIt(() -> r.enroll(new Student("B"), c)); }); // 0..capacity
        TESTS.put("multiplicity: student takes at most 3", k -> { Student s = new Student("A"); Registrar r = k.registrar(); for (int i = 0; i < 3; i++) r.enroll(s, new Course("C" + i, 5)); return throwsIt(() -> r.enroll(s, new Course("C9", 5))); }); // 0..3
        TESTS.put("no duplicate link", k -> { Student s = new Student("A"); Course c = new Course("CS101", 5); Registrar r = k.registrar(); r.enroll(s, c); return throwsIt(() -> r.enroll(s, c)); }); // a set of links
        TESTS.put("association class: grade seen from both ends", k -> { Student s = new Student("A"); Course c = new Course("CS101", 5); k.registrar().enroll(s, c).grade = 9; return s.enrollments.get(0).grade == 9 && c.enrollments.get(0).grade == 9; }); // shared link object
        TESTS.put("realization: payroll over Payable", k -> { List<Payable> staff = List.of(new Teacher("A", 100), new Teacher("B", 250)); return staff.stream().mapToLong(Payable::monthlyPaise).sum() == 350; }); // interface
        TESTS.put("generalization: role is polymorphic", k -> { List<Person> people = List.of(new Student("A"), new Teacher("B", 1)); return people.get(0).role().equals("student") && people.get(1).role().equals("teacher"); }); // inheritance
        TESTS.put("dependency: report card reads grades", k -> { Student s = new Student("A"); Registrar r = k.registrar(); r.enroll(s, new Course("X", 5)).grade = 8; r.enroll(s, new Course("Y", 5)); return ReportCard.print(s).equals("A: 2 course(s), average 8.0"); }); // ungraded skipped
    }
    static int failures(Kit kit, boolean print) {              // runs all tests
        int bad = 0;                                           // failures
        for (var t : TESTS.entrySet()) {                       // each test
            boolean ok;                                        // result
            try { ok = t.getValue().test(kit); } catch (RuntimeException e) { ok = false; } // crash = fail
            if (!ok) bad++;                                    // count
            if (print) System.out.println("  " + (ok ? "pass" : "FAIL") + "  " + t.getKey()); // show
        }
        return bad;                                            // 0 = all passed
    }

    public static void main(String[] args) {                   // demo, tests, mutants
        Kit kit = new Kit();                                   // real parts
        System.out.println("demo:");                           // the story
        School green = kit.school("Green Valley");             // composition owner
        green.addClassroom("1A"); green.addClassroom("1B");    // parts created by the whole
        System.out.println("  composition: " + green.name + " has " + green.classrooms().size() + " classrooms"); // 2
        Department maths = kit.department("Maths");            // aggregation owner
        Teacher meena = new Teacher("Meena", 6000000);         // exists before any department
        maths.hire(meena);                                     // join
        maths.dissolve();                                      // department closes
        System.out.println("  aggregation: after dissolve, " + meena + " still exists, department = " + meena.department); // null
        Registrar reg = kit.registrar();                       // association manager
        Student asha = new Student("Asha");                    // a student
        Course cs = new Course("CS101", 2), ma = new Course("MA101", 1); // two courses
        reg.enroll(asha, cs).grade = 9;                        // link + association-class data
        reg.enroll(asha, ma);                                  // ungraded link
        try { reg.enroll(new Student("Ravi"), ma); } catch (IllegalStateException e) { System.out.println("  multiplicity: " + e.getMessage()); } // capacity 1
        System.out.println("  dependency: " + ReportCard.print(asha)); // report
        List<Person> everyone = List.of(asha, meena);          // generalization
        System.out.println("  generalization: " + everyone);   // polymorphic toString
        green.close();                                         // the whole goes
        System.out.println("  composition: after close, classrooms = " + green.classrooms().size()); // 0
        System.out.println("tests on the real design:");       // checks
        int bad = failures(kit, true);                         // print each
        System.out.println("  " + (TESTS.size() - bad) + "/" + TESTS.size() + " passed"); // summary
        System.out.println("mutants (each must be killed by at least one test):"); // test strength
        Map<String, Kit> mutants = new LinkedHashMap<>();      // name -> buggy kit
        mutants.put("enroll stores one side only", new OneSidedEnroll()); // bug 1
        mutants.put("course capacity ignored", new NoCapacity()); // bug 2
        mutants.put("drop forgets the course side", new DropOneSide()); // bug 3
        mutants.put("move keeps the old department", new MoveKeepsOld()); // bug 4
        mutants.put("close keeps classrooms alive", new CloseKeepsRooms()); // bug 5
        mutants.put("dissolve leaves a dead link", new DissolveFiresTeachers()); // bug 6
        for (var m : mutants.entrySet()) {                     // each mutant
            int f = failures(m.getValue(), false);             // tests that noticed
            System.out.println("  " + m.getKey() + ": " + (f > 0 ? "killed by " + f + " test(s)" : "SURVIVED")); // verdict
        }
    }
}
```

Real output (JDK 21):

```text
demo:
  composition: Green Valley has 2 classrooms
  aggregation: after dissolve, teacher Meena still exists, department = null
  multiplicity: MA101 is full
  dependency: Asha: 2 course(s), average 9.0
  generalization: [student Asha, teacher Meena]
  composition: after close, classrooms = 0
tests on the real design:
  pass  composition: part knows its one owner
  pass  composition: closing the whole ends the parts
  pass  aggregation: parts outlive the whole
  pass  aggregation 0..1: moving leaves the old group
  pass  association: enroll links both ends
  pass  association: drop unlinks both ends
  pass  multiplicity: course capacity enforced
  pass  multiplicity: student takes at most 3
  pass  no duplicate link
  pass  association class: grade seen from both ends
  pass  realization: payroll over Payable
  pass  generalization: role is polymorphic
  pass  dependency: report card reads grades
  13/13 passed
mutants (each must be killed by at least one test):
  enroll stores one side only: killed by 7 test(s)
  course capacity ignored: killed by 3 test(s)
  drop forgets the course side: killed by 1 test(s)
  move keeps the old department: killed by 1 test(s)
  close keeps classrooms alive: killed by 1 test(s)
  dissolve leaves a dead link: killed by 1 test(s)
```

## 12. Dry run of the demo
> **In one line:** what each demo line proves about a relationship.
>
> **Picture:** ticking each item on a parts list as you test it.

| Demo step | Relationship | Result |
|---|---|---|
| `addClassroom("1A")`, `("1B")` | composition | 2 classrooms, each with `school == green` |
| `maths.hire(meena)` then `dissolve()` | aggregation | Meena still exists, `department = null` |
| enrol Asha in CS101 (grade 9) and MA101 | association class | 2 links on both sides |
| enrol Ravi in MA101 (capacity 1) | multiplicity | `MA101 is full` |
| `ReportCard.print(asha)` | dependency | average of graded links only: 9.0 |
| `List.of(asha, meena)` | generalization | `[student Asha, teacher Meena]` |
| `green.close()` | composition | 0 classrooms |

## 13. From words to relationships: a quick method
> **In one line:** read each sentence of the requirements and translate the verb into a relationship.
>
> **Picture:** a phrasebook from English to UML.

| Phrase in requirements | Relationship |
|---|---|
| "X is a type of Y" | generalization |
| "X can do Y-things" (a capability) | realization of an interface |
| "X consists of Ys", "Ys belong only to one X" | composition |
| "X has a list of Ys", "Y can move to another X" | aggregation |
| "X is linked to Y", "X knows its Y" | association |
| "X uses Y to do something" | dependency |
| "X and Y are linked, and the link has a date or amount" | association class |

## 14. Extensions: follow-ups that grow the school model
> **In one line:** each new requirement maps to a relationship; decide the relationship first, then the code follows.
>
> **Picture:** adding new boxes and arrows to the class diagram, each with its label.

| Follow-up | Relationship | Code change |
|---|---|---|
| Grades per enrolment | association class (already `Enrollment`) | add a `grade` field to `Enrollment`, not to `Student` or `Course` |
| A course has a waitlist | association with order | a queue of students in `Course`; `Registrar` moves the first one in when someone drops |
| Teaching assistants | generalization | `TeachingAssistant extends Student implements Payable` (both roles) or a role object if roles change over time |
| Departments own their budget | composition | `Budget` created and ended by `Department` |
| Prerequisites between courses | self-association | `Course` keeps a set of required courses; `Registrar` checks them on enrol |
| Several schools share teachers | aggregation | teachers stay independent; each school holds references |
| Report cards as PDF | dependency | a `PdfReport` that uses `ReportCard` data, with no stored reference |

**Interview tip:** say the relationship name and the multiplicity out loud ("a course has 0 to 30 students; enrolment is an association class carrying the grade"). That shows you understand the diagram, not only the code.

## 15. The concurrency angle: keeping both ends in sync under threads
> **In one line:** a two-sided association changes two objects, so both changes must happen under one lock, or readers see half a link.
>
> **Picture:** two office clerks enrolling students into the last seat at the same time.

- **Capacity race:** two enrolments can both see 29 of 30 seats and both add a student. The capacity check and the add must be one atomic step; lock per course.
- **Half-updated links:** `Registrar` updates the student side and the course side. Without a lock, another thread can see the student enrolled but the course not listing them. Do both under the course's lock (or one registrar lock).
- **Lock ordering:** an operation touching two courses (switching sections) takes both locks; always lock in a fixed order (by course id) to avoid deadlock, as in Day 5.
- **Composition and closing:** closing a school while a classroom is being added needs the school's lock, so no classroom outlives its school.
- **Read-mostly data:** reports read many objects; immutable snapshots (copies) avoid locking every course during a long report.

## 16. Common mistakes
> **In one line:** diagram and code errors that cost marks.
>
> **Picture:** a map with arrows pointing the wrong way.

- **Diamond on the wrong end.** The diamond sits on the whole (owner), not on the part.
- **Inheritance for "has-a".** `Car extends Engine` is wrong; a car *has* an engine.
- **Two-way links updated in two places**, so they drift apart (the one-sided mutants).
- **Multiplicity drawn but never enforced** in code or tests.
- **Many-to-many with link data stuffed into one side** (a `grade` field on `Student`); use an association class.
- **Public constructor for a composed part**, so parts appear without an owner.
- **Drawing every getter and setter**: the diagram becomes unreadable; show the important members only.
- **Too much UML.** In a 60-minute round, one class diagram and maybe one sequence diagram is plenty.

## 17. Every-corner checklist
> **In one line:** before you finish a diagram and its code.
>
> **Picture:** an inspector's clipboard.

- [ ] Each arrow type is the weakest one that is true.
- [ ] Every association has multiplicity on both ends.
- [ ] Each multiplicity has a check in code and a test.
- [ ] Two-way links change in one method only.
- [ ] Composed parts can only be created by their owner and are ended with it.
- [ ] Aggregated parts survive the whole and can move.
- [ ] Link data lives in an association class.
- [ ] Abstract classes and interfaces are marked (`<<abstract>>`, `<<interface>>`).
- [ ] A sequence diagram for the trickiest use case, if time allows.

## 18. Interview questions with answers
> **In one line:** common UML questions with short answers.
>
> **Picture:** flashcards with a symbol on the front and its meaning on the back.

1. **Aggregation vs composition?** Both are "has-a". In composition the whole creates and owns the parts and they die with it; in aggregation parts exist independently and can be shared or moved.
2. **Association vs dependency?** Association is a lasting reference (a field); dependency is temporary use (a parameter or local).
3. **How do you show an interface in a class diagram?** `<<interface>>` on the class, and a dashed line with a hollow triangle from the implementer.
4. **What does `0..*` mean?** Zero or more; `1..*` means at least one.
5. **How do you implement many-to-many in Java?** Collections on both sides kept in sync by one method, or a link (association) class stored on both sides or in a registry.
6. **When do you need an association class?** When the link has its own data, such as a grade, a date or a quantity.
7. **How do you enforce composition in Java?** Private constructor for the part, created only by the owner, final back-reference, no public way to move it.
8. **Why prefer one-directional associations?** Fewer references to keep consistent and fewer cycles.
9. **What is a sequence diagram used for in an interview?** To explain the order of calls in a use case and to find missing methods or classes.
10. **What does a state diagram add?** It lists every allowed transition, which turns directly into tests for allowed and forbidden moves.
11. **Is `Car` → `Wheel` composition or aggregation?** It depends on the requirements: in a car-rental system wheels are part of the car (composition); in a tyre-shop system wheels move between cars (aggregation).
12. **What does the `#` symbol mean?** Protected visibility.
13. **How do you show a static method?** Underlined in classic UML; in mermaid, a `$` after the method.
14. **What does navigability mean?** Which object can reach the other; an arrowhead shows the direction you can traverse.

## 19. Scenario-based questions
> **In one line:** modelling decisions you may be asked to defend.
>
> **Picture:** an architect answering a client's "what if?" questions.

1. **"Teachers can belong to two departments."** Change the multiplicity to `0..*`, store a set of departments on the teacher, and remove the "leave old department" step; update the test.
2. **"Record the date a student enrolled."** Add `enrolledOn` to `Enrollment`; the association class absorbs link data.
3. **"When a school closes, students move to another school."** Students are aggregated (independent), so they need a "transfer" use case; classrooms are composed and close with the school.
4. **"Show me the class diagram for a parking lot in two minutes."** `ParkingLot *-- ParkingFloor *-- ParkingSpot`, `Vehicle <|-- Car, Bike, Truck`, `Ticket --> Vehicle, ParkingSpot`, `SpotAssignmentStrategy <|.. NearestFirst`.
5. **"Your diagram has 25 classes."** Cut to the 6–10 that carry the requirements; mention the rest verbally.
6. **"A course can be cancelled; what happens to enrollments?"** Enrollments are composed into the link between student and course, so cancelling the course removes them from both sides through the registrar.
7. **"Why didn't you use inheritance for Student and Teacher sharing contact details?"** Inheritance is fine for a true is-a; if a person can be both student and teacher, switch to composition with roles (`Person` has `List<Role>`).
8. **"The interviewer asks for a sequence diagram of payment failure."** Draw the happy path, then an `alt` block for the failure branch with the compensating actions.

## 20. Practice tasks
> **In one line:** draw and code relationships yourself.
>
> **Picture:** tracing a map by hand to learn it.

1. Draw a class diagram for a library (Library, Book, BookCopy, Member, Loan) with multiplicities, then compare with Day 13.
2. Add a "teachers teach courses" association with `0..2` courses per teacher, in code and tests.
3. Write a mutant where `School.classrooms()` returns the real list, and a test that kills it.
4. Draw the state diagram for a parking ticket (issued, paid, exited, lost).

## 21. Quick revision
> **In one line:** six arrows on one card.
>
> **Picture:** a cheat sheet taped inside your notebook cover.

- `<|--` inheritance, `<|..` interface, `*--` owns (dies with), `o--` groups (survives), `-->` knows, `..>` uses.
- Diamond on the owner; triangle on the parent.
- Every multiplicity is a check and a test; two-way links change in one method.
- Class diagram for structure, sequence diagram for one flow, state diagram for one object's life.
