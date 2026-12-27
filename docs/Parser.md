# Kconfig Reader and Writer
The reader creates a `KconfigModel` from the text of a Kconfig file, the writer creates the text from the model.
Both use the syntax of the [Kconfig language](https://docs.kernel.org/kbuild/kconfig-language.html).

## Reading
Reading a file has four steps:
1. `KconfigPreprocessor` removes help texts, comments and white space at the end of a line, and joins lines that end with a backslash. The number of lines stays the same, so that error messages show the right line.
2. The ANTLR 3 grammar `LKC.g` creates the syntax tree.
3. `KconfigParserDispatcher` checks for syntax errors. If there is one, reading stops with the line number. An invalid part is never skipped.
4. `TreeProcessor` creates the `KconfigModel` from the syntax tree.

```java
KconfigModel model = new KconfigModelDeserializer().deserializeFromFile(Path.of("Kconfig"));
```

## Conditions
`KconfigExpressions` converts between Kconfig conditions and [LogicNG](https://github.com/logic-ng/LogicNG) formulas.

|Kconfig|Meaning|
|--------|-------|
|`!A`|not|
|`A && B`|and|
|`A \|\| B`|or|
|`y`, `n`|true, false|
|`A=n`, `A!=n`|the same as `!A`, `A`|
|`N=5`, `N<5`, `S="text"`|a variable with the comparison as name (class `KconfigComparison`)|

The type of a symbol is only known when the complete file was read. Therefore, comparisons with bool symbols are replaced at the end. Rule 2.2.11 in [KconfigToUVL.md](KconfigToUVL.md) lists all supported comparisons, the others stop with an error.\
Single characters such as `&`, `|` and `~` are not valid in Kconfig and are reported as syntax errors.

## Select
All `select` lines of a symbol are stored in one formula:

|Kconfig|Formula|
|--------|-------|
|`select A`|`A`|
|`select A if B`|`!B \| A`|
|both lines|`A & (!B \| A)`|

The writer splits the formula into one line per symbol again. In `!B | A`, the last positive symbol is the selected one.

## Writing
```java
String text = new KconfigModelSerializer().serialize(model);
```
Symbols are written after the symbols they depend on, if possible. Kconfig does not need this order, it only makes the file easier to read.\
When elements really depend on each other, e.g., `A` on `B` and `B` on `A`, writing stops with the error "Dependency loop", because Kconfig does not accept such a file. This includes `select` and the conditions of menus and choices, but not the conditions of prompts and default values.
