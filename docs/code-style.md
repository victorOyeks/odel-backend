# ODeL backend · code style

The first rule is simplicity. Write code that a new developer can read top to bottom and understand without jumping around.
The services and the package layout (controller / service / repository / entity / dto / client / config) stay as they are; these rules are about how the code inside them is written.

## Readability

1. **Full names.** `student`, `semester`, `registration`, `calendarChoice`, never `s`, `c`, `o`, `x`, `r`. Lambda parameters too (`course -> course.units()`).
2. **Plain `for` loops** when a stream does more than one simple `filter` or `map`. No streams that filter, map, group and collect in one chain.
3. **One step per line.** No ternaries inside constructor or method arguments, no nested ternaries, no assignments hidden inside conditions.
4. **Long argument lists go one per line**, especially record constructors.
5. **Short methods with names that say what they do.** Split a long method into steps (`coursesAlreadyChosen`, `closingNote`), each a few lines.
6. **`if` statements over clever switch expressions** that build strings; a switch is fine for a plain choice between enum values.
7. **Braces on every `if`**, even a one-line throw.
8. **A one-line comment** on every public service method, and on any business rule that is not obvious (why, not what).
9. **No clever abstractions.** No generic helpers that hide what happens, no extra interfaces or layers with one implementation, no reflection tricks. Repetition of a few simple lines is better than an abstraction nobody can follow.
10. **Records are fine for DTOs**; keep each one on its own lines when it has more than three fields.

## Speed at scale (thousands of students, many universities)

1. **No database or internal-API call inside a loop.** Load what the loop needs in one query or one batched call before the loop, then look it up in a `Map`.
2. **Filter, sort, count and page in the database**, not in Java after loading everything.
3. **Every list endpoint is paginated** and caps the page size.
4. **Every query has an index** that matches its `WHERE` and `ORDER BY` (start with `tenant_id`).
5. **No HTTP call inside an open transaction.** Read from the other service first, then open the transaction.
6. **Scheduled jobs work in batches** and never make one remote call per student.
7. **Caches have a size limit and an expiry.**

## Behaviour

A refactor never changes what an endpoint returns, its errors, or its messages. Unit tests and the end-to-end journeys (`e2e-tests`) must pass unchanged.
