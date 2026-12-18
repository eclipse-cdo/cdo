## Code Formatting: Logical Grouping and Blank Lines

### Logical Statement Grouping

- Separate distinct logical operations and processing phases with exactly one blank line.
- Keep semantically related statements together without intervening blank lines.
- Keep object creation, configuration, and immediate use in one contiguous block. Avoid interleaving operations on unrelated objects.
- Prepare dependencies before creating the objects that use them. Declare local variables close to their first use.
- Related declarations and operations may share a block when they form one coherent step.

### Control Flow and Braces

- **Mandatory rule:** Precede each new control-flow statement (including `while`, `do`, `try`, `switch`, `for`, and `synchronized`) with exactly one blank line if and only if the preceding non-blank line is not an opening block brace (`{`). If the preceding non-blank line is an opening block brace, there must be no intervening blank line. The sole logical-grouping exception is `if`, as specified below.
- For `if`, omit the preceding blank line when the condition primarily uses a variable initialized immediately before it.
- Never insert blank lines immediately before or after an opening brace.
- **Never insert a blank line immediately before a closing block brace (`}`).** This applies to every block, including type and method bodies, without exception.
- Insert one blank line after a closing brace before the next independent statement, except when followed by another closing brace.
- Keep syntactically connected branches (`else`, `else if`, `catch`, `finally`) together without blank lines.
- Format `do`/`while` with `} while (condition);` on the same line.
- Separate independent `switch` case/default groups with one blank line. Keep consecutive labels belonging to the same group together.

These mandatory structural blank-line rules take precedence over logical statement grouping. Before reporting a coding task as complete, inspect all added and modified Java code and correct any violations of these rules.

## Java Visibility

Use Java visibility according to the actual API relationship.

- Use `private` when a member is only used by its declaring type.
- Use `public` when production code in another type needs to access the member.
- Use `protected` only when inheritance is genuinely part of the design.
- Do not use `protected` merely to obtain its package visibility.
- Avoid package-private visibility as an artificial package boundary.
- In particular, do not make production APIs package-private merely because all current callers happen to reside in the same package.
- Do not force tests into production packages merely to access package-private production code.
- Do not introduce production test seams solely to make a test easier to write.

## Java Type Layout

Nested types must always be placed at the end of their enclosing type.

This applies to:

- nested classes
- nested interfaces
- nested enums
- nested records

Do not place nested types between fields, constructors, or ordinary methods.

## Javadoc

Every Java type must have Javadoc.

This includes:

- top-level classes
- top-level interfaces
- top-level enums
- top-level records
- nested classes
- nested interfaces
- nested enums
- nested records

Every top-level and nested Java type Javadoc must contain:

```java
@author <Full Name>
```

**Documentation-specific exception:** Nested documentation classes representing Chapters must not contain an `@author` tag. The top-level Article class carries the author attribution. This exception does not remove the requirement for Chapter Javadoc and does not apply to ordinary nested Java types. Follow the documentation-specific author attribution rules in `releng/org.eclipse.emf.cdo.releng.help/DOC-FRAMEWORK.md` for documentation sources.

Never generate one-line Javadoc comments.

Bad:

```java
/** Represents a capture result. */
```

Use normal multi-line Javadoc instead:

```java
/**
 * Represents a capture result.
 *
 * @author Eike Stepper
 */
```

There must always be an empty Javadoc line before the Javadoc tag list.

The empty line must contain only the normal Javadoc prefix:

```java
 *
```

For example:

```java
/**
 * Coordinates the Capture AI workflow for a pending paper.
 *
 * @author Eike Stepper
 */
```

Do not place `@author`, `@param`, `@return`, `@throws`, or other tags directly after the description without that empty Javadoc line.

Do not generate mechanical Javadoc that merely restates the Java declaration in prose.

Use correct capitalization for domain and technology names such as:

- CDO
- MCP
- AI
- PDF
- JSON
- SWT
- JFace
- Eclipse
- Java

## Avoid unjustified implementation downcasts

Production code should respect existing API/SPI abstraction boundaries. When code operates on an abstraction, use that abstraction consistently. Do not downcast to concrete implementations merely to access functionality that conceptually belongs to the abstraction.

Extend an existing abstraction when necessary to express its responsibilities, even if the required operation currently has only one caller. Do not introduce new `Internal*` interfaces, adapters, or other abstraction layers solely to eliminate a downcast.

Within implementation code, a downcast to a concrete implementation class is acceptable when the concrete type is an intentional implementation invariant or when the collaborating classes are inherently implementation-specific. Concrete implementation checks must reflect genuine implementation-specific behavior, not compensate for missing functionality in an existing abstraction.

When deciding, prefer the simplest architecture that reflects the actual ownership and coupling:

- Fix or extend an existing abstraction when the required capability conceptually belongs to the abstraction, regardless of the number of callers.
- Use an existing abstraction consistently rather than introducing implementation-specific branches with different semantics.
- Keep implementation-specific collaboration concrete when introducing an abstraction would only mirror implementation details or serve a tightly coupled implementation path.
- Tests may freely use and downcast to concrete implementation classes. Do not add production API/SPI solely for tests.

Do not hide questionable casts behind helpers, reflection, or artificial interfaces. The goal is correct abstraction boundaries, not elimination of casts as such.

## CDO Test Design and Execution

### CDO Native/Legacy Model Compatibility in Tests

CDO tests must remain compatible with both **Native** and **Legacy** model configurations unless a test explicitly targets only one mode.

In Legacy Mode, generated EMF model objects are not necessarily CDO-native implementations. Therefore:

- **Do not down-cast objects returned as `CDOObject` to generated model interfaces.** For example, this is invalid in Legacy Mode:

  ```java
  Customer customer = (Customer)transaction.getObject(customerID);
  ```

  Convert through the underlying `EObject` when a generated model instance is needed, e.g. with `CDOUtil.getEObject(...)`.

- Conversely, when CDO-specific access is required for a generated `EObject`, use `CDOUtil.getCDOObject(...)`.

- **Do not use generated package singletons directly**, such as:

  ```java
  Model1Package.eINSTANCE
  ```

  Use the package supplied by the test framework instead, e.g.:

  ```java
  getModel1Package()
  ```

  The Native/Legacy `ModelConfig` provides the generated `EPackage` appropriate for the active test configuration.

When adding or generating tests, preserve this abstraction consistently. Never assume that the concrete Java object simultaneously implements both the generated model interface and `CDOObject`.


### CDO Test Resource Paths

- In tests, do not normally use complete model resource paths as hard-coded string literals. Fixed full paths can collide with resources created by other test cases.
- Construct test resource paths with `getResourcePath(String path)` so that the test framework can provide the test-specific resource location.
- Use a literal full resource path only when a test intentionally needs a specific globally fixed path and that requirement is explicit.


### CDO Test Placement and Base Classes

Tests in `org.eclipse.emf.cdo.tests` must use the established config-test hierarchy and package-based suite discovery.

- **Scenario-independent tests** must:
  - extend `org.eclipse.emf.cdo.tests.config.impl.PlainTest`;
  - be placed in `org.eclipse.emf.cdo.tests.plain`;
  - run through the synthetic `Scenario[PLAIN]` exactly once.

- **General scenario-dependent CDO tests** must be placed in `org.eclipse.emf.cdo.tests.general` and use the normal `ConfigTest` hierarchy, typically through `AbstractCDOTest` or another appropriate config-test base class.

- Do not add concrete general test classes directly to the root `org.eclipse.emf.cdo.tests` package.

- Keep tests in established special-purpose packages when that package is itself part of the suite organization, in particular `org.eclipse.emf.cdo.tests.bugzilla` and `org.eclipse.emf.cdo.tests.issues`.

- `org.eclipse.emf.cdo.tests.plain` and `org.eclipse.emf.cdo.tests.general` are discovered automatically by the test-suite infrastructure. Do not add explicit per-class registrations when package discovery already covers the test.

- `PlainTest` inheritance is the semantic criterion for plain-test routing. A registered `PlainTest` is excluded from normal configured scenarios and runs exactly once under `Scenario[PLAIN]`.

- Do not create new tests that directly extend JUnit `TestCase` when they can participate in the CDO config-test infrastructure. A direct `TestCase` is only appropriate for an exceptional test that cannot reasonably use `PlainTest`, for example because package-private production access requires the test to remain in a specific production package. Do not widen production API merely to satisfy this placement rule.

Before adding a new test, determine whether it needs repository/session/model scenario configuration. If it does not, use `PlainTest` in `.plain`; otherwise use the appropriate config-test base class and package.

### CDO Test Scenario Selection

- For external CDO test-scenario selection, do not guess property names, syntax, factory types, or capabilities. Read the canonical test-framework JavaDocs starting at `IScenario`; consult `RepositoryConfigFactory` for repository capabilities and `DBConfigFactory` for DB extensions.
- The primary system properties are `cdo.test.scenario`, `cdo.test.repository`, `cdo.test.session`, and `cdo.test.model`. For syntax, precedence, valid factory types, and capabilities, consult the canonical JavaDocs above.
- CDO tests launched through Eclipse MCP are ordinary JUnit tests and must use `pluginTest=false`.
- The few Lifecycle Management tests that require p2 at runtime are the exception and require a PDE Plug-in Test launch; this is not the normal CDO test mode.

### CDO Test Suite Execution

- Run complete CDO test suites through their established static `suite()` methods, such as `AllTestsMEMBranches.suite()` or `AllTestsMEMAudit.suite()`.
- Never substitute project-wide, package-wide, or automatic JUnit test-class discovery for an established CDO test suite.
- The `ConfigTestSuite` infrastructure applies scenario-specific `@Requires` and `@Skips` constraints during suite construction. Bypassing it can execute tests under unsupported repository configurations and produce misleading failures.
- Direct execution of individual test classes or methods is permitted for focused testing and diagnostics, but does not replace suite-based validation. Verify the effective scenario and required capabilities.
- Before starting a complete suite, verify that the JUnit launch targets the intended suite and honors its `suite()` method.
- If the available test launcher cannot execute the suite correctly, report this limitation instead of substituting a different launch mechanism or claiming full-suite validation.
- Always report the executed suite, effective scenario, test counts, failures, errors, and whether execution completed normally.
- Use ordinary JUnit with `pluginTest=false`, as specified above.

## CDO Test Access, Reflection, and Dynamic Proxies

### Public Visibility in Internal Packages

Java `public` visibility must not be confused with a supported public API.

Classes and methods in `internal` packages may be `public` when direct access from tests or collaborating implementation classes is appropriate.

- Prefer a direct, compile-time-checked call to an existing `public` method over reflective access to a package-private or private method.
- Do not introduce or retain package-private visibility merely to keep an implementation method hidden from tests.
- Do not create artificial production methods or test-only accessors solely to expose implementation details.
- Do not make fields public merely to let tests manipulate private state.
- Respect OSGi package exports and Eclipse API Tools restrictions.

### Reflection in Tests

**Do not use Java reflection to access production methods, constructors, or fields.**

This includes:

- `Class.getDeclaredMethod()`, `getDeclaredField()`, and `getDeclaredConstructor()`
- `AccessibleObject.setAccessible()`
- Reflective invocation of methods or constructors
- Reflective mutation of private or final fields
- String-based discovery of implementation classes or members

Prefer direct method calls, existing APIs, suitable test subclasses, and behavioral verification.

### Dynamic Proxies and Test Doubles

**Do not use `java.lang.reflect.Proxy` or `Proxy.newProxyInstance()` as a shortcut for implementing test doubles.**

Prefer, in order:

1. Existing concrete implementations or test fixtures.
2. Small, explicitly named fake or stub implementations.
3. Anonymous implementations or subclasses with explicitly defined behavior.

Avoid generic invocation handlers that dispatch by method name and return default values for unrecognized methods.

Use dynamic proxies only when a concrete technical requirement makes them necessary, not merely to avoid implementing interface methods.

If reflection or a dynamic proxy appears unavoidable, explain the specific technical constraint and obtain approval before introducing it. Existing occurrences are not precedent; audit them when touching the surrounding code and remove them when ordinary Java mechanisms are practical.

### Mandatory Pre-Completion Audit

Before reporting a coding task as complete:

1. Inspect all newly added and modified Java files, including untracked files.
2. Search for reflection, dynamic proxies, and method-name-based dispatch.
3. Review every introduced or changed member visibility.
4. Verify that no production test seam was introduced merely for test convenience.
5. Remove accidental reflection imports and obsolete helpers.
6. Report any remaining exceptions explicitly, with file paths and justification.

Passing JDT, JUnit, or `git diff --check` does not replace this audit.

**Do not report the task as complete while an unapproved violation remains.**

## CDO Wire Protocol

- Review every CDO wire-format change for its effect on `CDOProtocolVersion.VALUE` and increment the protocol version when appropriate.
- Maintain the version history in `CDOProtocolVersion.java`; each new version comment must contain the exact GitHub issue title followed by its issue number, in the established format.
- CDO client and server protocol versions must match exactly. Do not add mixed-version compatibility machinery unless explicitly requested.

## CDO Installer example mirrors

Never modify files under these repository-relative paths unless the user explicitly instructs otherwise:

- `plugins/org.eclipse.emf.cdo.examples.installer/examples/`
- `plugins/org.eclipse.net4j.examples.installer/examples/`

These trees are generated/mirrored from canonical example projects by project builders / Ant scripts. Do not edit them directly. Only flag changes there if they were edited independently, diverge from the canonical source, or contain unrelated changes.

## CDO/Net4j Documentation

The following four documentation plug-ins share the same documentation framework and authoring conventions:

- `plugins/org.eclipse.emf.cdo.doc`
- `plugins/org.eclipse.net4j.doc`
- `plugins/org.eclipse.net4j.util.doc`
- `plugins/org.eclipse.net4j.db.doc`

For every task that reads or modifies files in any of these plug-ins, first read `releng/org.eclipse.emf.cdo.releng.help/DOC-FRAMEWORK.md`. Treat it as the authoritative repository-local reference for the shared documentation framework and established authoring conventions.

In particular, every intended `@snip` example must be explicitly embedded in the appropriate article, chapter, or section Javadoc through a valid `{@link}` reference. Declaring a snippet alone does not cause it to appear in the generated documentation. Follow the snippet integration rules in `DOC-FRAMEWORK.md`.
