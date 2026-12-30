# Transformation from Kconfig to UVL feature model

The transformation from Kconfig to UVL is a two-step process:
1. Features are created from symbols, choices and menus
2. `depends on` and `select` are converted into groups or constraints

A user selects symbols, but not menus and choices: they are there exactly if their conditions are met. Therefore, every configuration of the Kconfig file is one configuration of the feature model.

There are two strategies. Both keep the same configurations, but they write different attributes:
- ONEWAY only writes attributes that say something about the model, e.g., `prompt`, `default` or `visible`.
- ROUNDTRIP also writes the attributes that only the way back needs: `name`, `sourceFile` and `factoryId` of the root, `active`, `optionalChoice`, `hasSelectDep`, `named`, `ifBlock`, `undefined`, `undefinedSelect`, `dependsOn` and `select`.

The examples show the attributes of ONEWAY, unless ROUNDTRIP is named.

The rules for the transformation are the following:

> ## Rule 2.1.1: Root
> A feature with the name `Kconfig-Root` is always created and used as the root of the feature model. No symbol can have this name, because Kconfig does not allow the character `-`. UVL needs quotes for it.\
> It is abstract, and its attribute `mainmenu` stores the title of the file: `mainmenu "Router"` becomes `mainmenu 'Router'`. When there are several titles, the last one is used, as in Kconfig. With ROUNDTRIP, the attributes `name`, `sourceFile` and `factoryId` also store the name and the file of the Kconfig model. All these attributes are left out in the following examples.

> ## Rule 2.1.2: Bool Symbol
> Let $s$ be a bool symbol.\
> Then one feature with the name of $s$ is created in an optional group below the root, or below the menu that contains $s$.\
> The prompt of $s$ is stored in the attribute `prompt`, and its condition in the attribute `visible` (see rule 2.2.7). When $s$ has no prompt, the feature gets the attribute `hidden`, and rule 2.2.6 decides when it is selected.\
> The `default` lines of $s$ are stored in the attribute `default`, separated by a semicolon. `def_bool X` is the same as `bool` with `default X`.\
> E.g., the Kconfig file:
> ```kconfig
> config A
>     bool "Networking support"
>
> config B
>     bool "Debug messages"
>     default y if A
>     default n
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             A {prompt 'Networking support'}
>             B {default 'y if A; n', prompt 'Debug messages'}
> ```
> UVL cannot store a single quote in a text yet. Until then, `'` is replaced with `’`.

> ## Rule 2.1.3: Tristate Symbol
> Let $s$ be a tristate symbol.\
> Then rule 2.1.2 is applied, and with ROUNDTRIP, the feature also gets the attribute `active false`, so that the way back knows the type.\
> Kconfig only allows the value `m` when the symbol `MODULES` is selected. A symbol with another name can have this meaning too, when it has the line `modules` (before Linux 5.14: `option modules`). The line is stored in the attribute `modules`. In all rules, `MODULES` stands for this symbol then. If the file defines `MODULES`, an optional feature `s_MODULE` with the attribute `module` is created below $s$. Linux uses the same name in its C code. The values are:
>
> |Value of $s$|Feature $s$|Feature `s_MODULE`|
> |-|-|-|
> |`n`|not selected|not selected|
> |`m`|selected|selected|
> |`y`|selected|not selected|
>
> Rule 2.2.12 describes the constraints. If the file does not define `MODULES`, a tristate symbol has the same values as a bool symbol in Kconfig. So only the feature $s$ is created, and a warning is logged. This is often the case when only a part of the Kconfig files is transformed.\
> E.g., the Kconfig file:
> ```kconfig
> config MODULES
>     bool "Modules"
>
> config T
>     tristate "T"
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             MODULES {prompt 'Modules'}
>             T {prompt 'T'}
>                 optional
>                     T_MODULE {module true}
> constraints
>     T_MODULE => MODULES
> ```

> ## Rule 2.1.4: Menu
> Let $m$ be a menu.\
> Then one abstract feature is created. Its name is the text of $m$ (rule 2.1.7). The symbols of $m$ are created in an optional group below it. A menu without `depends on` is always there, so its feature is mandatory.\
> E.g., the Kconfig file:
> ```kconfig
> menu "Network"
>
> config A
>     bool "A"
>
> endmenu
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         mandatory
>             Network {abstract true}
>                 optional
>                     A {prompt 'A'}
> ```
> The line `visible if` of a menu does not hide the menu. It is an additional condition for every prompt in it, also in the menus inside (rule 2.2.7). It is stored in the attribute `visibleIf` of the menu. Several lines are separated by `; `, all of them have to be met.

> ## Rule 2.1.5: Bool Choice
> Let $c$ be a bool choice.\
> Then one abstract feature is created. It has the name of $c$, or its prompt if $c$ has no name (rule 2.1.7). The symbols of $c$ are created below it in
> - an alternative group, because exactly one symbol has to be selected
> - a group with the cardinality `[0..1]`, when $c$ has the line `optional`
>
> A choice without `depends on` is always there, so its feature is mandatory.\
> E.g., the Kconfig file:
> ```kconfig
> choice CH
>     bool "CH"
>
>     config X
>         bool "X"
>
>     config Y
>         bool "Y"
>
> endchoice
>
> choice O
>     bool "O"
>     optional
>
>     config V
>         bool "V"
>
>     config W
>         bool "W"
>
> endchoice
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         mandatory
>             CH {abstract true, prompt 'CH'}
>                 alternative
>                     X {prompt 'X'}
>                     Y {prompt 'Y'}
>             O {abstract true, prompt 'O'}
>                 [0..1]
>                     V {prompt 'V'}
>                     W {prompt 'W'}
> ```

> ## Rule 2.1.6: Tristate Choice
> Let $c$ be a tristate choice. Without an own type, a choice has the type of its first symbol.\
> In Kconfig, either one symbol has the value `y` and all others `n`, or any number of symbols has the value `m`, also none of them.
>
> If the file does not define `MODULES`, the value `m` is not possible, and rule 2.1.5 is applied. Otherwise, the group gets the cardinality `[0..n]`, where $n$ is the number of symbols, and with ROUNDTRIP, the attribute `optionalChoice` stores whether $c$ has the line `optional`. Then the following constraints are added:
> - $MODULES | !c | x_1 | ... | x_n$ if $c$ is not `optional`: without modules, one of the symbols is selected
> - $!x | x\_MODULE | C_y \& !x_1 \& ... \& !x_n$ for every symbol $x$, with all other symbols: $x$ can only be `y` when all others are `n`, and when the conditions $C$ of the choice are `y` (rule 2.2.12). A bool symbol has no feature `x_MODULE`, because it is never `m`
>
> With both, and only with ROUNDTRIP, the feature of $c$ gets the attribute `active false`, so that the way back knows the type.\
> E.g., the Kconfig file:
> ```kconfig
> config MODULES
>     bool "Modules"
>
> choice CH
>     tristate "CH"
>
>     config X
>         tristate "X"
>
>     config Y
>         tristate "Y"
>
> endchoice
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             MODULES {prompt 'Modules'}
>         mandatory
>             CH {abstract true, prompt 'CH'}
>                 [0..2]
>                     X {prompt 'X'}
>                         optional
>                             X_MODULE {module true}
>                     Y {prompt 'Y'}
>                         optional
>                             Y_MODULE {module true}
> constraints
>     X_MODULE => MODULES
>     Y_MODULE => MODULES
>     MODULES | !CH | X | Y
>     !X | X_MODULE | !Y
>     !Y | Y_MODULE | !X
> ```

> ## Rule 2.1.7: Name of a Menu or Choice
> A menu has no name in Kconfig, and most choices do not have one either.\
> Then the feature gets the text of the menu or the prompt of the choice as name. A choice without a prompt is called `choice`.
> - The characters `.` and `"` are not allowed in UVL names. They are replaced by `_`
> - If a symbol, the root or another menu or choice already has this name, `_2`, `_3` etc. is added
>
> When the name of a menu was changed, its text is stored in the attribute `prompt`. For a choice, this attribute is always there.\
> When a choice has a name in Kconfig, ROUNDTRIP adds the attribute `named true`, so that the way back writes it again.\
> E.g., the Kconfig file:
> ```kconfig
> menu "Linux 2.6"
>
> choice
>     prompt "Memory policy"
>
>     config A
>         bool "A"
>
>     config B
>         bool "B"
>
> endchoice
>
> endmenu
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         mandatory
>             "Linux 2_6" {abstract true, prompt 'Linux 2.6'}
>                 mandatory
>                     "Memory policy" {abstract true, prompt 'Memory policy'}
>                         alternative
>                             A {prompt 'A'}
>                             B {prompt 'B'}
> ```

> ## Rule 2.1.8: Number or Text
> Let $v$ be a symbol with the type `int`, `hex` or `string`.\
> Then one Integer or String feature with the name of $v$ is created. UVL has no hexadecimal numbers, so the feature of a `hex` symbol gets the attribute `hex true`, and its constraints contain decimal numbers.\
> In Kconfig, the user cannot switch $v$ off. It has a value exactly if its conditions are met, so rule 2.2.5 is applied as for menus and choices. When the user does not see $v$ (no prompt, or the condition of the prompt is not met), it only has a value if one of its default values applies.
>
> The value is restricted by constraints:
> - `range L U` becomes $v => v >= L \& v <= U$. It is also stored in the attribute `range` for the way back
> - When the user does not see $v$, the default decides the value: `default D` becomes $v => v == D$. A default outside of the range is changed to the nearest limit, as Kconfig does it
> - Several lines with conditions are used in their order: the first one whose condition is met counts
>
> In the condition of another element, $v$ always counts as `n`, as in Kconfig.\
> E.g., the Kconfig file:
> ```kconfig
> config NET
>     bool "Network"
>
> config PORT
>     int "Port"
>     range 1 1024
>     default 80
>     depends on NET
>
> config BASE
>     hex
>     default 0x10 if NET
>     default 0x20
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             NET {prompt 'Network'}
>                 mandatory
>                     Integer PORT {default '80', range '1 1024', prompt 'Port'}
>         mandatory
>             Integer BASE {default '0x10 if NET; 0x20', hidden true, hex true}
> constraints
>     BASE & NET => BASE == 16
>     BASE & !NET => BASE == 32
>     PORT => PORT >= 1 & PORT <= 1024
> ```
> Not exact:
> - The UVL library can only read numbers from -2147483648 to 2147483647. A constraint with a larger number, e.g., `0xC0000000`, is left out with a warning. The value is still in the attribute
> - A number with a prompt but without a value is allowed in Kconfig. A UVL Integer always has a value
> - When a default is another number, it is not compared with the range

> ## Rule 2.1.9: Symbol with Several Definitions
> Kconfig allows several definitions $d_1$, ..., $d_n$ of the same symbol $s$. Let $Y_i$ be all conditions of $d_i$: its `depends on` lines, and the conditions of the menus and `if` blocks around it.\
> Then the definitions are merged into one before all other rules are applied:
> - $s$ gets the line `depends on Y_1 || ... || Y_n`
> - The condition of every `default`, `select` and `range` line of $d_i$ is combined with $Y_i$
> - The prompt is shown when the condition of one of the definitions with a prompt is met. When the texts are different, the first one is used and a warning is logged
> - $s$ is placed in the innermost menu or `if` block that contains all definitions. The conditions of this menu are not a part of $Y_i$
>
> E.g., the Kconfig file:
> ```kconfig
> config B
>     bool "B"
>
> config C
>     bool "C"
>
> config A
>     bool "A"
>     depends on B
>
> config A
>     bool
>     default y
>     depends on C
> ```
> is the same as this file, and is transformed to:
> ```text
> config A
>     bool "A" if B
>     default y if C
>     depends on B || C
> ```
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             B {prompt 'B'}
>             C {prompt 'C'}
>             A {default 'y if C', visible 'B', prompt 'A'}
> constraints
>     A => B | C
>     !B => (A <=> (B | C) & C)
> ```
> ROUNDTRIP writes the merged definition.
>
> When one of the definitions is in a choice, $s$ stays a symbol of this choice, as in Kconfig. The conditions around the choice are not a part of $Y_i$ then. Its other definitions have a `depends on` and `select`, but their `default` lines have no effect, and a prompt outside of the choice is an error in the file. Both are reported with a warning, and the prompt is left out.

> ## Rule 2.2.1: Dependency on one Bool Symbol
> Let $s$ be a symbol, choice or menu that is not inside of a menu or choice.\
> Let `depends on t` be the first line of $s$ where $t$ is a bool symbol.\
> Then $s$ is moved below $t$:
> - a symbol into an optional group, because it can be left out
> - a choice or menu into a mandatory group, or into an optional group if rule 2.2.5 applies
>
> A feature has only one parent, so all other lines are transformed with rule 2.2.2 or 2.2.5.\
> E.g., the Kconfig file:
> ```kconfig
> config B
>     bool "B"
>
> config A
>     bool "A"
>     depends on B
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             B {prompt 'B'}
>                 optional
>                     A {prompt 'A'}
> ```

> ## Rule 2.2.2: Other Dependencies
> Let $s$ be a symbol with the line `depends on Y`, and let rule 2.2.1 not apply.\
> Then the constraint $s => Y$ is created.\
> E.g., the Kconfig file:
> ```kconfig
> config A
>     bool "A"
>     depends on B || !C
>
> config B
>     bool "B"
>
> config C
>     bool "C"
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             A {prompt 'A'}
>             B {prompt 'B'}
>             C {prompt 'C'}
> constraints
>     A => B | !C
> ```

> ## Rule 2.2.3: Dependency on a Constant
> `depends on n` means that the user can never change the symbol. The feature gets the attribute `hidden` and keeps its `prompt`, and the constraint $!s$ is created. As in rule 2.2.4, it is an error when another symbol selects $s$.\
> `depends on y` has no effect and is left out.

> ## Rule 2.2.4: Select
> Let $s$ be a symbol with the lines `select t_1`, ..., `select t_n`.\
> Then one constraint $s => T_1 \\& ... \\& T_n$ is created:
> - `select t` becomes $t$
> - `select t if Y` becomes $Y => t$
>
> With ROUNDTRIP, the attribute `hasSelectDep` stores the position of the constraint, so that it becomes a `select` again on the way back.\
> E.g., the Kconfig file:
> ```kconfig
> config A
>     bool "A"
>
> config B
>     bool "B"
>     select A
>     select C if A
>
> config C
>     bool "C"
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             A {prompt 'A'}
>             B {prompt 'B'}
>             C {prompt 'C'}
> constraints
>     B => A & (A => C)
> ```
>
> In Kconfig, `select t` switches $t$ on even if the `depends on` of $t$ is not met. This is an error in the Kconfig file, and Linux reports it as "unmet direct dependencies". The feature model treats it as an error too: $s$ can only be selected when the `depends on` of $t$ is met. A solver checks where this can happen, and a warning is logged for each of these symbols, e.g., `A depends on D, but is also selected by B` (class `KconfigUnmetDependencies`). ROUNDTRIP writes the same lines as in the original file again.

> When $t$ is a symbol of a choice, `select t` has no effect in Kconfig: only the user and the `default` of the choice decide which symbol is selected. So no constraint is created for $t$, and a warning is logged, e.g., `A selects X, but X is a symbol of a choice`. With ROUNDTRIP, the line is stored in the attribute `undefinedSelect`, like the `select` of an undefined symbol in rule 2.2.10.

> ## Rule 2.2.5: Condition of a Choice or Menu
> Let $c$ be a choice or menu that is not always there. This is the case when
> - $c$ has a `depends on` that rule 2.2.1 does not cover, or
> - $c$ is a choice, and every symbol in it has its own `depends on`. If none of them is met, the choice is empty
>
> Then the feature of $c$ is optional, and the constraint $c <=> Y$ is created, where $Y$ contains all conditions of $c$: its `depends on` lines, the feature above $c$ if that is not always there, and for the second case one of the conditions of the symbols.\
> When $Y$ is more than one single `depends on` line of $c$, the constraint $c => Y_i$ is also created for every line that rule 2.2.1 does not cover. They are needed for the way back.\
> E.g., the Kconfig file:
> ```kconfig
> config B
>     bool "B"
>
> config C
>     bool "C"
>
> choice CH
>     bool "CH"
>     depends on B || C
>
>     config X
>         bool "X"
>
>     config Y
>         bool "Y"
>
> endchoice
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             B {prompt 'B'}
>             C {prompt 'C'}
>             CH {abstract true, prompt 'CH'}
>                 alternative
>                     X {prompt 'X'}
>                     Y {prompt 'Y'}
> constraints
>     CH <=> B | C
> ```

> ## Rule 2.2.6: Symbol that the User Cannot Choose
> Let $s$ be a symbol without a prompt. It is selected exactly when its default value applies or when another symbol selects it.\
> Then the constraint $s <=> (D && Y) | S$ is created, where
> - $D$ contains the `depends on` lines of $s$, and the feature above $s$ if that is not always there
> - $Y$ is true when the first `default` whose condition is met has a value other than `n`
> - $S$ is true when another symbol selects $s$
>
> When $s$ is always there, its feature becomes mandatory instead. When it can never be there, the constraint is $!s$. This is also the case for every symbol without a prompt in a choice, and for a choice without a prompt.\
> Default values of all other symbols are only a suggestion for the user and create no constraint.\
> E.g., the Kconfig file:
> ```kconfig
> config B
>     bool "B"
>     select A
>
> config C
>     bool "C"
>
> config A
>     bool
>     default y if C
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             B {prompt 'B'}
>             C {prompt 'C'}
>             A {default 'y if C', hidden true}
> constraints
>     B => A
>     A <=> C | B
> ```
>
> A line `imply s if C` of another symbol $t$ is only a suggestion when the user can choose $s$. For a symbol without a prompt, it works like one more default value: $Y$ is also true when $t$ is selected and $C$ is met. In contrast to `select`, the `depends on` of $s$ still has to be met. ROUNDTRIP and ONEWAY store these lines in the attribute `imply` of $t$, e.g., `imply 'B; C if D'`. This is the rule of Linux 5.7 and later. Before, a symbol implied with `y` could not be `m`.

> ## Rule 2.2.7: Condition of a Prompt
> Let $s$ be a symbol with the prompt `"Text" if P`. The user can only choose $s$ if $P$ is met. Otherwise $s$ is treated like a symbol without a prompt.\
> When $s$ is in a menu with `visible if Z`, the condition is $P \& Z$, or only $Z$ if the prompt has no condition.\
> Then $P$ is stored in the attribute `visible`, and the constraint $!P => (s <=> (D && Y) | S)$ is created, where $D$, $Y$ and $S$ are the same as in rule 2.2.6. It is shorter when $s$ is always or never selected, e.g., $!P => s$.\
> For a choice, $P$ is only one more condition in rule 2.2.5.\
> E.g., the Kconfig file:
> ```kconfig
> config B
>     bool "B"
>
> config C
>     bool "C"
>
> config A
>     bool "A" if B
>     default y if C
>
> config E
>     bool "E" if B
>     default y
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             B {prompt 'B'}
>             C {prompt 'C'}
>             A {default 'y if C', visible 'B', prompt 'A'}
>             E {default 'y', visible 'B', prompt 'E'}
> constraints
>     !B => (A <=> C)
>     !B => E
> ```

> ## Rule 2.2.8: Symbol Below Another Symbol of a Choice
> Let $x$ be a symbol of a choice, and $s$ a symbol that directly follows $x$ and depends on it, with `depends on x` or with the condition of its prompt.\
> Then Kconfig shows $s$ as an extra option of $x$, and not as an alternative to it. Therefore, $s$ is transformed as if it was written after the choice, usually to an optional feature below $x$. The same is done for the symbols that directly follow $s$ and depend on $s$ or $x$.\
> On the way back, $s$ is written after the choice. The configurations stay the same.\
> E.g., the Kconfig file:
> ```kconfig
> choice CH
>     bool "CH"
>
>     config X
>         bool "X"
>
>     config X2
>         bool "X2"
>         depends on X
>
>     config Y
>         bool "Y"
>
> endchoice
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         mandatory
>             CH {abstract true, prompt 'CH'}
>                 alternative
>                     X {prompt 'X'}
>                         optional
>                             X2 {prompt 'X2'}
>                     Y {prompt 'Y'}
> ```

> ## Rule 2.2.9: If Block
> Let $s$ be a symbol, choice or menu inside the block `if X`.\
> Then $s$ is transformed as if it had the line `depends on X`. This is the meaning of a block in Kconfig. With nested blocks, $s$ gets one such line for each of them. The content of a menu or choice does not need it, because the menu or choice already has the condition.\
> With ROUNDTRIP, the conditions are also stored in the attribute `ifBlock`, the outer one first, e.g., `ifBlock 'X; !A'`. So the way back can write the blocks again. ONEWAY does not store them, and writes `depends on`.\
> E.g., the Kconfig file:
> ```kconfig
> config X
>     bool "X"
>
> if X
>
> config A
>     bool "A"
>
> if !A
>
> config B
>     bool "B"
>
> endif
>
> endif
> ```
> is transformed with ONEWAY to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             X {prompt 'X'}
>                 optional
>                     A {prompt 'A'}
>                     B {prompt 'B'}
> constraints
>     B => !A
> ```
> With ROUNDTRIP, `A` also has the attribute `ifBlock 'X'`, and `B` has `ifBlock 'X; !A'`.

> ## Rule 2.2.10: Undefined Symbol
> Let $u$ be a symbol that is used in the file, but not defined in it.\
> In Kconfig, $u$ always has the value `n`, and `select u` has no effect. This often happens when only a part of the Kconfig files is transformed. A warning with the name is logged.
>
> With ONEWAY, $u$ is replaced by `n` in all conditions, and `select u` is left out. There is no feature for $u$. A condition that can never be met then becomes `depends on n` (rule 2.2.3).
>
> With ROUNDTRIP, $u$ is transformed to a feature with the attribute `undefined`, and the constraint `!u` is added. So the feature can never be selected, and all conditions stay as they are. No feature is moved below $u$. A constraint for `select u` would forbid the feature that selects $u$, so it is stored in the attribute `undefinedSelect` of this feature, e.g., `undefinedSelect 'u; v if X'`. The way back writes the original conditions and does not define $u$.\
> E.g., the Kconfig file, in which `FOO` and `BAR` are not defined:
> ```kconfig
> config X
>     bool "X"
>
> config A
>     bool "A"
>     depends on FOO || X
>     select BAR
>
> config B
>     bool "B"
>     depends on FOO
> ```
> is transformed with ONEWAY to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             X {prompt 'X'}
>                 optional
>                     A {prompt 'A'}
>             B {hidden true, prompt 'B'}
> constraints
>     !B
> ```
> and with ROUNDTRIP to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             A {undefinedSelect 'BAR', prompt 'A'}
>             B {prompt 'B'}
>             BAR {undefined true}
>             FOO {undefined true}
>             X {prompt 'X'}
> constraints
>     A => FOO | X
>     B => FOO
>     !BAR
>     !FOO
> ```
> In conditions of prompts and in default values, $u$ is replaced by `n` with both strategies. Their text is stored in an attribute, so nothing is lost.

> ## Rule 2.2.11: Comparison
> Let `X=V` be a comparison in a condition, e.g., in `depends on` or in the condition of a prompt. `X!=V` is the negation of it.
>
> |Type of $X$|Example|UVL|
> |  -----  |  -----  |  -----  |
> |bool, or a choice|`X=y`, `X=n`|$X$, $!X$|
> |bool, and $V$ is a bool symbol too|`X=V`|$X \& V \\| !X \& !V$|
> |`int` or `hex`|`X=5`|$X \& X == 5$|
> |`int` or `hex`|`X<5`, `X>=5`|$!X \\| X < 5$, $X \& X >= 5$|
> |`string`|`X="text"`|$X \& X == 'text'$|
> |tristate|`X=y`, `X=m`, `X=n`|$X \& !X\_MODULE$, $X\_MODULE$, $!X$ (rule 2.2.12)|
> |tristate, and $V$ is a bool or tristate symbol|`X=V`|both have the same value|
> |not defined|`X!=n`|nothing, the result is always the same|
>
> A number or text can have no value (rule 2.1.8). In Kconfig, this is the same as an empty text, which comes before every other value. Therefore, the constraint also checks if the feature is there.\
> For a symbol that is not defined, Kconfig compares its name as a text. So `X!=n` is always true, although $X$ alone counts as `n`. Compared with a number, `n`, `m` and `y` are the numbers 0, 1 and 2.\
> A number has no value when the user does not see it and no default applies. If it has a `range` without `0`, Kconfig still compares the limit that is nearest to `0`. So this case is added when it changes the result: with `range 5 9` and the prompt `"N" if A`, `N>4` becomes $N \& N > 4 \\| !N \& !A$.\
> On the way back, comparisons with numbers, texts and tristate symbols are written again. The others are written without a comparison, e.g., `depends on X` instead of `depends on X=y`.\
> E.g., the Kconfig file:
> ```kconfig
> config NET
>     bool "Network"
>
> config PORT
>     int "Port"
>
> config SECURE
>     bool "Secure connection"
>     depends on NET=y && PORT!=80
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             NET {prompt 'Network'}
>             SECURE {prompt 'Secure connection'}
>         mandatory
>             Integer PORT {prompt 'Port'}
> constraints
>     SECURE => NET & !(PORT & PORT == 80)
> ```
> Stops with an error:
> - `<`, `<=`, `>` and `>=` for symbols that are not numbers
> - Symbols of different types, e.g., a number and a text
> - Numbers that need more than 32 bits

> ## Rule 2.2.12: Values of Tristate Symbols
> A condition in Kconfig has the value `n`, `m` or `y`: `&&` is the lower and `||` the higher one of two values, and `!m` is `m`. For a condition $Y$ with tristate symbols, let
> - $Y_m$ be true when $Y$ is `m` or `y`: a symbol $t$ becomes $t$, and $!t$ becomes $!(t \& !t\_MODULE)$
> - $Y_y$ be true when $Y$ is `y`: a symbol $t$ becomes $t \& !t\_MODULE$, and $!t$ becomes $!t$
>
> The constant `m` in a condition is only possible with modules: its $Y_m$ is `MODULES`, and its $Y_y$ is `false`. The result of a comparison is never `m`, so both are the same. For a tristate symbol without a feature `t_MODULE`, `t_MODULE` is `false`.
>
> The rules 2.2.1 to 2.2.11 use $Y_m$, because this is enough to select a feature. For every tristate symbol $s$ with a feature `s_MODULE`, the following constraints decide between `m` and `y`:
> - $s\_MODULE => MODULES$
> - $s => s\_MODULE | Y_y$ for every `depends on Y` of $s$ and of the menus and `if` blocks around it
> - $s\_MODULE => !(t_y \& C_y)$ for every other symbol $t$ with `select s if C`. When $t$ is a bool symbol, its own `depends on` lines are a part of $C$
> - When the prompt has a condition $P$ or does not exist: $s => s\_MODULE | P_y | S_y | !P_m \& D_y$ and $s\_MODULE => P_m | !D_y$, where $D$ and $S$ are the default values and `select` lines as in rule 2.2.6
>
> Constraints that are always true are left out. As in rule 2.2.4, `y` is an error when the `depends on` of $s$ is only `m`, even if another symbol selects $s$.\
> E.g., the Kconfig file:
> ```kconfig
> config MODULES
>     bool "Modules"
>
> config A
>     tristate "A"
>
> config B
>     tristate "B"
>     depends on A
> ```
> is transformed to:
> ```uvl
> features
>     "Kconfig-Root"
>         optional
>             MODULES {prompt 'Modules'}
>             A {prompt 'A'}
>                 optional
>                     A_MODULE {module true}
>             B {prompt 'B'}
>                 optional
>                     B_MODULE {module true}
> constraints
>     B => A
>     A_MODULE => MODULES
>     B_MODULE => MODULES
>     B => B_MODULE | A & !A_MODULE
> ```
> `A || !A` is not always true, because its value is `m` when `A` is `m`. So `depends on A || !A` is not left out.
>
> ROUNDTRIP also stores conditions that contain the constant `m` or compare a tristate symbol, in the attributes `dependsOn` and `select` of the feature, e.g., `dependsOn 'A!=y'` and `select 'B if A=m'`. The constraints are not enough for the way back: they are the same for `A!=y` and `!A`, but when $A$ is `m`, the first condition is `y` and the second one is `m`.

> ## Rule 2.3.1: Way back to Kconfig (roundtrip)
> This rule is used when the root is `Kconfig-Root`, so when the model came from Kconfig. All other models were written in UVL. For them, ROUNDTRIP uses the rules in [UVLToKconfig.md](UVLToKconfig.md).
>
> The rules 2.1.1 to 2.2.12 are reversed. The attributes decide what a feature becomes:
>
> |Feature|Kconfig|
> |  --------  |  -------  |
> |`Kconfig-Root` as root (in UVL files from older versions: `Kconfig` with the attribute `name`)|nothing, but its attribute `mainmenu` is written as the first line|
> |with an alternative group|bool choice|
> |with the group cardinality `[0..1]`|bool choice with `optional`|
> |with an or group that contains at least one tristate feature|tristate choice|
> |with the group cardinality `[0..n]` for $n$ features, at least one of them tristate|tristate choice, with `optional` if `optionalChoice` is not `false`|
> |with one of these groups and the attribute `active`|tristate choice|
> |any other `abstract` feature|menu|
> |below a bool symbol $t$|symbol, choice or menu with `depends on t`|
> |Integer or String feature|`int` or `string` symbol, `hex` with the attribute `hex true`|
> |with the attribute `active`|tristate symbol|
> |with the attribute `module`|nothing, it is a value of the symbol above it|
> |any other feature|bool symbol|
> |`hidden` without `prompt`|symbol without a prompt|
> |`hidden` with `prompt`|symbol with `depends on n`|
> |`visible`|condition of the prompt|
> |`visibleIf`|`visible if` of a menu|
> |`imply`|`imply` lines|
> |`modules`|`modules` or `option modules`|
> |`default`|one `default` line for each value|
> |`range`|one `range` line for each value|
> |`ifBlock`|`if` blocks around the element. All elements of a block are written together|
> |`named`|choice with its name|
> |`undefined`|nothing, the symbol was not defined before either|
> |`undefinedSelect`|`select` of undefined symbols and of symbols of a choice|
> |`dependsOn`, `select`|the stored condition instead of the one from the constraint. When the constraint was changed, the attribute is not used|
>
> A constraint $a => Y$ becomes `select` when `hasSelectDep` points to it, and `depends on Y` otherwise. A constraint $c <=> Y$ of rule 2.2.5 becomes `depends on Y` when $c$ has no other `depends on` and $Y$ contains more than the conditions of its symbols and of the feature above it. The constraints of rules 2.1.6, 2.1.8, 2.2.6 and 2.2.7 and the constraint `!u` of rule 2.2.10 are left out, and also all constraints of rule 2.2.12. In all other constraints, a feature `s_MODULE` is replaced by `false`, so that the conditions are the same as in the file again.
>
> When a condition in `ifBlock` is not a condition of the feature anymore, because the feature model was changed, the element is written without blocks, and its conditions with `depends on`.
>
> A choice without the attribute `named` is written without its name and with `prompt` instead of a type, e.g., `prompt "Memory policy"`. The type is only needed when it is not the one of all symbols in the choice, or when there is no prompt. If another element depends on the choice, the name is written too, because this is not possible without it. The attribute `prompt` of a menu is its text.
>
> A choice contains only symbols. The transformation stops with a `NotSupportedVariabilityTypeException` for:
> - an or group without a tristate feature
> - a choice with another group
> - an alternative or or group below a member of an alternative or or group
>
> Such groups are only possible when the model was changed in UVL. Use ONEWAY then.

> ## Rule 2.3.2: Restoring the Structure of a UVL Model (roundtrip)
> When a Kconfig file contains metadata ([rule 1.3.1](UVLToKconfig.md)), it was created from a model that was written in UVL. First, the rules 2.1.1 to 2.2.12 are applied. Then ROUNDTRIP restores the structure:
> - `root`: the feature of the symbol becomes the root, and `Kconfig-Root` is removed.
> - `alternative p` and `[0..1] p`: the feature of the choice is removed, and its group becomes a group of $p$. The constraint for the choice (rule 2.2.5) is removed, the constraints of its symbols stay. The `default` lines of the choice become default values of $p$
> - `or p` and `[l..u] p`: all symbols with the same comment become one group of $p$
> - `feature f`: the feature gets the name, type, cardinality and attributes of $f$. All constraints use the new name
> - `value c`: the feature of the symbol is removed, and the feature of $c$ gets its type. All constraints use the feature of $c$
> - `constraint t`: the constraint is added, if the model does not have the same one already. The Kconfig file has more configurations than the feature model then, because Kconfig cannot check this constraint
>
> The transformation from UVL writes some values that are not in the UVL model. These attributes are not created: `prompt` with the name of the feature, `hidden` and `default 'y'` for a feature that is always there, `hidden` for a feature that can never be selected, and `default '0'` for a number.\
> When somebody changed the prompt in Kconfig, the feature gets the new text in the attribute `prompt`. It is the same for the default value, if the prompt has no condition and the symbol is not in a choice.
>
> E.g., the Kconfig file of rule 1.3.1 is transformed to:
> ```uvl
> features
>     Car
>         mandatory
>             Engine
>                 alternative
>                     Gas
>                     Electric
> ```
> An or group with the symbols `DAB` and `FM` is transformed to:
> ```uvl
> features
>     Radio
>         or
>             DAB
>             FM
> constraints
>     !(DAB) => FM
> ```
> The constraint comes from the `default` line (rule 2.2.7). It only repeats the or group now, but it is not removed. Finding such constraints is an optimization of the feature model, and not part of the transformation, so that the transformation stays fast. It can be done afterwards with the `IModelOptimizer` of TraVarT core and its strategy `CONSTRAINT`, but `DefaultCoreModelOptimizer` does not find these constraints yet.
>
> Except for the constraints that are added, the configurations never change. When the file was changed and the metadata does not fit anymore, it is ignored with a warning, and the element is transformed like any other one. This is the case when:
> - There is not exactly one symbol with the metadata `root`, or not all other elements depend on it. Then all metadata is ignored
> - The choice does not depend on $p$, or its group is not the one in the metadata, e.g., because of a new line `optional`
> - The choice of an alternative group is not always there together with $p$, e.g., because of a new `depends on`. A solver checks this
> - The symbols of an or group or of a group with a cardinality do not all depend on $p$ directly, or their conditions do not ensure the bounds of the group anymore, e.g., because the line `default y` was removed. For an or group, a single constraint is almost always enough to see this. Otherwise, a solver checks it. A symbol without the comment is not part of the group
> - Some symbols of a group are always there with $p$, and others are not. Then the constraints of the UVL model already decide about the group
> - The feature in the metadata has another name or type than the symbol, or two symbols have the same feature
> - The value of a number or text does not only depend on its other symbol
> - A constraint uses a feature or attribute that does not exist anymore, or the UVL library cannot read it
> - The metadata is not valid, or not directly above a `config` or `choice` line. It is also not read in files that are included with `source`

## Not working
Lost without a message:
- `comment`
- `help` texts

Stops with an error:
- Comparisons that rule 2.2.11 does not support
- The macro language of Linux 4.18 and later, e.g., `$(cc-option,-m32)`, `$(shell,...)` or a variable such as `CC := gcc`. Kconfig runs these commands on the computer of the user, so their result is not part of the file. Therefore, complete Kconfig models of current Linux versions cannot be read
- Variables and patterns in the path of a `source` line, `rsource` and `osource` (see [Included files](Parser.md#included-files))
- A choice that is defined more than once, and a symbol that belongs to more than one choice (rule 2.1.9)

Other known problems:
- The way back reads the range and value of a number or text from its attributes. Changes of the constraints with numbers or texts in the UVL model have no effect
- `menuconfig` is treated like `config`
- When a condition of `dependsOn` or `select` is always or never met, there is no constraint for it. So the way back always writes it
