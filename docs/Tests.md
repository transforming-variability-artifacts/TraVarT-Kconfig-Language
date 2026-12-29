# Tests

|Test|What it checks|
|--------|-------|
|`KconfigSyntaxTest`|Reading and writing Kconfig syntax|
|`KconfigLoopTest`|Files in which only menus or choices depend on each other are written, real dependency loops are an error|
|`KconfigMetadataTest`|The metadata in Kconfig files that come from UVL: what is written, how it restores the structure, and changed files|
|`KconfigRootTest`|The name of our root feature, also when a symbol is called `Kconfig`|
|`KconfigMainMenuTest`|The title of the file (`mainmenu`), and the way back|
|`KconfigPromptTest`|Prompts and `select` on the way to UVL and back, also through a UVL file|
|`KconfigChoiceTest`|When a choice or menu is there, whether it can be empty and which symbols belong to it, with the exact number of configurations|
|`KconfigDependsOnTest`|Where `depends on` places a feature in UVL, and that nothing is lost on the way back|
|`KconfigIfBlockTest`|`if` blocks keep all configurations with both strategies, and the round trip writes them again|
|`KconfigComparisonTest`|Comparisons in conditions, e.g., `A=y`, `N<5` and `S="text"`, and the way back|
|`UvlNumberAndTextTest`|Integer and String features of UVL models (ONEWAY): the symbols, their default values, their limits and constraints with their values|
|`KconfigModuleTest`|The values `n`, `m` and `y` of tristate symbols, compared with `kconfiglib`|
|`KconfigVisibleIfTest`|Menus with `visible if`, compared with `kconfiglib`|
|`KconfigImplyTest`|Symbols with `imply`, compared with `kconfiglib`|
|`KconfigEmptyNumberTest`|Comparisons with a number that has no value|
|`KconfigSourceTest`|Files that include other files with `source`|
|`KconfigDefinitionTest`|Symbols that are defined more than once|
|`KconfigUnmetDependencyTest`|`select` that ignores a `depends on`: when it is reported, and that UVL does not allow it|
|`KconfigNumberAndTextTest`|Symbols with the type `int`, `hex` and `string`: when they are there, their values, and the way back|
|`KconfigNameTest`|UVL names that are not valid in Kconfig are changed everywhere, without two equal names|
|`KconfigUndefinedSymbolTest`|Symbols that are used but not defined have the value `n` with both strategies, and the round trip writes the same file again|
|`KconfigChoiceNameTest`|Choices without a name and type, as in real Kconfig files, and the names of menus and choices in UVL|
|`KconfigMenuContentTest`|What menus and choices can contain, and clear errors for groups that Kconfig does not support|
|`KconfigToUvlSemanticsTest`|Kconfig to UVL keeps all valid configurations|
|`UvlToKconfigSemanticsTest`|UVL to Kconfig keeps all valid configurations|
|`UvlToKconfigRandomTest`|All configurations of 1,000 small random UVL models with both strategies, also after the way back and a second time with ROUNDTRIP, and random configurations of 1,291 larger ones: Kconfig must allow the same|
|`KconfigHiddenSymbolTest`|Symbols that the user cannot choose, conditions of prompts, default values, and the way back, with the exact number of configurations|
|`KconfigConsoleTest`|Nothing is written to the console, and a condition that cannot be transformed is an error|
|`KconfigParallelTest`|Transformations that run at the same time do not change each other|
|`KconfigModelStatisticsTest`|Number of elements and constraints|
|`KconfigTest`|106 Kconfig files of Linux 2.6.9 to UVL and back, and 1,291 UVL models to Kconfig|

## Comparing the Configurations
The two semantics tests do not compare texts. They list all valid configurations of a small model before and after the transformation, and both lists must be the same.
- `UvlConfigurations` lists the configurations of a UVL model
- `KconfigConfigurations` lists the configurations of a Kconfig file. It follows the rules of Kconfig and does not use code of the plugin

Only bool symbols are supported.

## Known Defects
A test with `@Disabled` shows a known defect. Its name starts with the number of the defect.\
When you fix a defect, enable its test. When you find a new one, add a small test for it.

To run the disabled tests as well, use:

`mvn test -Djunit.jupiter.conditions.deactivate=org.junit.*DisabledCondition`

`KconfigTest` contains the number of UVL models that cannot be transformed yet (`KNOWN_FAILURES`). `UvlToKconfigRandomTest` contains the number of models with a wrong result (`KNOWN_WRONG_MODELS`). When a fix makes more models work, the tests fail and the numbers have to be lowered.

## Linux Files
`src/test/resources/linux269_clean` contains 106 Kconfig files of Linux 2.6.9. Each file is used on its own, so symbols from other files are missing. They were added at the end of the files as placeholders.

A placeholder needs a prompt. Without one, Kconfig never lets the user switch it on, and everything that depends on it can never be selected. Therefore, the 950 placeholders have the type and prompt of their definition in Linux 2.6.11, the closest version that is publicly available. If Linux defines a symbol without a prompt or does not define it, its name is the prompt.

