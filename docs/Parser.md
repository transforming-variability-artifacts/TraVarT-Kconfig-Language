# Kconfig Reader and Writer
The reader creates a `KconfigModel` from the text of a Kconfig file, the writer creates the text from the model.
Both use the syntax of the [Kconfig language](https://docs.kernel.org/kbuild/kconfig-language.html).

## Reading
Reading a file has four steps:
1. `KconfigPreprocessor` removes help texts, comments and white space at the end of a line, and joins lines that end with a backslash. Comments that start with `# travart:` are metadata ([rule 1.3.1](UVLToKconfig.md)). They are removed too, but `KconfigParserDispatcher` adds them to the next symbol or choice. The number of lines stays the same, so that error messages show the right line.
2. The ANTLR 3 grammar `LKC.g` creates the syntax tree.
3. `KconfigParserDispatcher` checks for syntax errors. If there is one, reading stops with the line number. An invalid part is never skipped.
4. `TreeProcessor` creates the `KconfigModel` from the syntax tree.

```java
KconfigModel model = new KconfigModelDeserializer().deserializeFromFile(Path.of("Kconfig"));
```
Possible file names are, e.g., `Kconfig`, `Kconfig.debug`, `Config.in` and `car.Kconfig`. When the command line transforms a whole folder, it only finds files that end with `.Kconfig`.

## Included files
`source "drivers/pci/Kconfig"` is replaced by the statements of this file (class `KconfigIncludes`).

- **Folder:** the paths start at the top folder of the source code, also for the main file `arch/i386/Kconfig`. Therefore, the reader starts at the folder of the main file and searches upwards. It uses the nearest folder that contains most of the files that the main file includes.
- **Missing file:** reading stops with an error. A file that includes itself is an error too.
- **Only a text:** `deserialize(String, Format)` does not know a folder. The `source` line is left out with a warning, and the symbols of the file are not defined (rule 2.2.10 in [KconfigToUVL.md](KconfigToUVL.md)).
- **Way back:** the result is one file with everything.

Variables in a path (e.g., `$ARCH`), patterns (e.g., `*/Kconfig`), `rsource` and `osource` are not supported.

## Not supported
The macro language of Linux 4.18 and later is a syntax error, with the line number in the message:
- Macros and functions, e.g., `$(cc-option,-m32)` or `$(shell,echo 1)`
- Variables, e.g., `CC := gcc` or `X = 1`

`help` texts and `comment` are read, but not stored in the model, so they are lost.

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
|`select A if B`|`B => A`|
|both lines|`A & (B => A)`|

The writer splits the formula into one line per symbol again. Only an implication shows clearly which symbol is selected, because LogicNG can change the order of `!B | A`. UVL files from older versions contain this form. They can still be read, the last positive symbol is the selected one then.

## Writing
```java
String text = new KconfigModelSerializer().serialize(model);
```
The writer keeps the order of the file or feature model. Only symbols that depend on a later symbol are moved behind it, if possible. Kconfig does not need this, it only makes the file easier to read.\
The symbols of a choice are never moved: without a `default` line, Kconfig selects the first one that the user can choose.\
When elements really depend on each other, e.g., `A` on `B` and `B` on `A`, writing stops with the error "Dependency loop", because Kconfig does not accept such a file. This includes `select` and the conditions of menus and choices, but not the conditions of prompts and default values.
