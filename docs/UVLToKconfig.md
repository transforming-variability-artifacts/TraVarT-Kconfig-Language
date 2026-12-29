# Transformation from UVL feature model to Kconfig

The transformation from UVL to Kconfig is a two-step process:
1. Symbols and choices are created from the feature tree
2. Constraints are added to the symbols: as `depends on`, or by switching a symbol on

The rules for the transformation are the following. The strategy and the root of the feature model decide where they are used:

|Strategy|Model written in UVL|Model that came from Kconfig (root `Kconfig-Root`)|
|--------|-------|-------|
|ONEWAY|rules 1.1.1 to 1.2.8|rules 1.1.1 to 1.2.8|
|ROUNDTRIP|rules 1.1.1 to 1.3.1, with metadata|way back, [rule 2.3.1](KconfigToUVL.md)|

When the Kconfig file of a model that was written in UVL is transformed back, the new feature model has the same configurations. The metadata of ROUNDTRIP restores the root and the groups. The symbols have the order of the features in the UVL model, as far as the kinds of groups allow it, and the way back keeps the order of the Kconfig file. When constraints already decide about some features of a group, its structure can be different.

> ## Rule 1.1.1: Feature
> Let $f$ be a feature.\
> Then one bool symbol with the name of $f$ is created.\
> The prompt is the text that Kconfig shows to the user:
> - $f$ has the attribute `prompt`: the text of the attribute
> - $f$ has the attribute `hidden`: no prompt, the user cannot see the symbol
> - otherwise: the name of $f$
>
> The root feature is always selected. Therefore, its symbol has no prompt and gets the line `default y`.\
> The attribute `visible` becomes the condition of the prompt, e.g., `visible 'A'` becomes `bool "Text" if A`. Its constraint from rule 2.2.7 is not needed anymore and is left out.\
> The attribute `default` becomes the `default` lines of the symbol, e.g., `default 'y if A; n'` becomes `default y if A` and `default n`. `default true` and `default false` are possible too.

> ## Rule 1.1.2: Optional Group
> Let $f$ be a feature in an optional group and $p$ the parent feature of the group.\
> Then the symbol of $f$ depends on $p$.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             A
>             B {prompt 'Text for B'}
>             C {hidden true}
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A"
>     depends on Root
>
> config B
>     bool "Text for B"
>     depends on Root
>
> config C
>     bool
>     depends on Root
> ```

> ## Rule 1.1.3: Mandatory Group
> Let $f$ be a feature in a mandatory group and $p$ the parent feature of the group.\
> Then the symbol of $f$ has no prompt, gets the line `default y` and depends on $p$. So $f$ is selected exactly when $p$ is, and the user cannot change it. On the way back, rule 2.2.6 makes it mandatory again.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         mandatory
>             A
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool
>     default y
>     depends on Root
> ```

> ## Rule 1.1.4: Alternative Group
> Let $G$ be the $i$-th alternative group of the feature $p$, starting with 0.\
> Then one choice with the prompt `ALT_i_p` is created. When the model already has a feature with this name, `_` is added. It depends on $p$ and contains the symbols of all features in $G$. It has no name and no type, because Linux does not allow them anymore. Its type is the one of its first symbol, so it is a bool choice.\
> A group with the cardinality `[1..1]` is transformed in the same way, and also `[0..1]`, but then the choice gets the line `optional`. Rule 1.1.9 describes all other cardinalities.\
> The attribute `default` of $p$ can contain features of $G$, e.g., `default 'A if X; B'`. These values are written at the choice, and not at the symbol of $p$.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         alternative
>             A
>             B
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> choice
>     prompt "ALT_0_Root"
>     depends on Root
>
>     config A
>         bool "A"
>
>     config B
>         bool "B"
>
> endchoice
> ```

> ## Rule 1.1.5: Or Group
> Kconfig has no direct counterpart for an or group.\
> Let $G$ be an or group of the feature $p$, and let $a_1$, $a_2$, ..., $a_n$ be the features in $G$.\
> Then every symbol depends on $p$, as in an optional group. For one symbol $a_k$, the prompt gets a condition: the user can only change it if another symbol of $G$ is selected. Otherwise, `default y` switches it on. So at least one feature of $G$ is always selected.\
> $a_k$ is the last feature of $G$ that has no condition from a constraint, or another one if this is not possible. If $G$ contains only one feature, rule 1.1.3 is applied.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         or
>             A
>             B
>             C
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A"
>     depends on Root
>
> config B
>     bool "B"
>     depends on Root
>
> config C
>     bool "C" if A || B
>     default y
>     depends on Root
> ```

> ## Rule 1.1.6: Group Below a Feature of an Alternative Group
> A choice of Kconfig contains only the features of its own group. Therefore, all groups below such a feature are written outside of the choice.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         alternative
>             A
>                 optional
>                     A1
>             B
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> choice
>     prompt "ALT_0_Root"
>     depends on Root
>
>     config A
>         bool "A"
>
>     config B
>         bool "B"
>
> endchoice
>
> config A1
>     bool "A1"
>     depends on A
> ```

> ## Rule 1.1.7: Names
> In Kconfig, the name of a symbol contains only the letters `A` to `Z` and `a` to `z`, digits and `_`. The words of the Kconfig language (e.g., `if` or `select`) and the values `y`, `n` and `m` are not allowed either.\
> Let $f$ be a feature with another name. Then:
> - Every character that is not allowed is replaced by `_`
> - `_` is added to a word of the Kconfig language
> - If the new name is already used, `_2`, `_3` etc. is added. A valid name is never changed
>
> The new name is used in all conditions. Without the attribute `prompt`, the prompt shows the original name (rule 1.1.1). A feature with this attribute and a mandatory feature lose it. All changed names are written to the log.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             "LHS/RHS"
>             select
> constraints
>     select => "LHS/RHS"
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config LHS_RHS
>     bool "LHS/RHS"
>     depends on Root
>
> config select_
>     bool "select"
>     depends on Root
>     depends on LHS_RHS
> ```
> The replacement `_` is the constant `DEFAULT_REPLACEMENT` in `KconfigNames`. For a single transformation, it can be given to the constructor, e.g., `new KconfigModelOneWayTransformer("X")`. It has to be valid in a Kconfig name.\
> ROUNDTRIP does the same for symbols, and for choices with a name. Menus and all other choices keep their name, because it is only a text.

> ## Rule 1.1.8: Integer or String Feature
> Let $n$ be an Integer or String feature.\
> Then one symbol with the type `int` or `string` is created, or `hex` if $n$ has the attribute `hex true`. It has the name and the prompt of $n$.\
> In Kconfig, the user cannot switch such a symbol off, it always has a value when its `depends on` is met. Therefore:
> - If $n$ is mandatory and has no features below it, the symbol depends on the parent of $n$
> - Otherwise, there is a second symbol with the type bool and the name `nCheck`. It is created with the rules for all other features, and is used wherever the feature $n$ is needed. The symbol with the value depends on it
>
> The attribute `default` becomes the `default` lines of the value. A number without such a line for all cases gets `default 0`, because Kconfig needs a number. The attribute can be written in two ways:
> - As a normal value of UVL, e.g., `default 80` or `default 'two words'`. A number of a feature with `hex true` is converted, e.g., `255` becomes `0xFF`. A text gets quotes: `default "two words"`
> - In the syntax of Kconfig, e.g., `default '80 if A; 443'` or `default '"a" if A; "b"'`. The name of another feature is not a text: Kconfig uses the value of this feature
>
> A value that does not fit to the type of the feature is lost, e.g., `default 2.5` for an Integer feature. A warning is logged.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         mandatory
>             Integer PORT {prompt 'Port', default '80'}
>         optional
>             String HOST
> constraints
>     HOST => PORT != 80
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config PORT
>     int "Port"
>     default 80
>     depends on Root
>
> config HOSTCheck
>     bool "HOST"
>     depends on Root
>     depends on PORT!=80
>
> config HOST
>     string "HOST"
>     depends on HOSTCheck
> ```
> Kconfig has no numbers with decimal places. A Real feature becomes a bool symbol, its value is lost with a warning.

> ## Rule 1.1.9: Group Cardinality
> Kconfig has no direct counterpart for a group with a cardinality such as `[1..2]`.\
> Let $G$ be a group of the feature $p$ with $n$ features and the cardinality $[l..u]$, except for `[0..1]` and `[1..1]` (rule 1.1.4). Then every symbol depends on $p$, as in an optional group, and these conditions are added:
> - At least $l$ features: when $p$ is selected, one of every $n-l+1$ features of $G$ is selected. This is the same as rule 1.1.5 for each of these combinations
> - At most $u$ features: one of every $u+1$ features of $G$ is not selected
>
> They are written like the clauses of constraints (rule 1.2.2). When a bound needs more than 4,000 combinations, it is left out with a warning, e.g., for at most 2 of 30 features.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         [1..2]
>             A
>             B
>             C
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A"
>     depends on Root
>
> config B
>     bool "B"
>     depends on Root
>
> config C
>     bool "C" if A || B
>     default y
>     depends on Root
>     depends on !B || !A
> ```

> ## Rule 1.2.1: Implication
> Let $C$ be a constraint $a => Y$, where $a$ is a feature and $Y$ is any expression.\
> Then the symbol of $a$ gets the line `depends on Y`. It makes no difference if the constraint is in the section `constraints` or an attribute of a feature, e.g., `A {constraint B => C}`. When $Y$ consists of several parts that are combined with `&`, every part gets its own line. The rules 1.2.2 to 1.2.8 describe all other cases.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             A
>             B
>             C
> constraints
>     A => B | C
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A"
>     depends on Root
>     depends on B || C
>
> config B
>     bool "B"
>     depends on Root
>
> config C
>     bool "C"
>     depends on Root
> ```

> ## Rule 1.2.2: Other Constraints
> Every constraint can be split into clauses such as `A | B | !C`. A configuration is valid when at least one part of every clause is met. For example, `A <=> B` consists of the clauses `!A | B` and `A | !B`.\
> All symbols get a fixed order, in which every feature comes after the features above it. The constraint is written at the last symbol of each clause, so a symbol only reacts to earlier symbols, and symbols never depend on each other. Let $a$ be the last symbol, and $Y$ the other parts of the clause:
> - The clause contains $!a$: $a$ gets the line `depends on Y`. This is rule 1.2.1
> - The clause contains $a$: $a$ is switched on when $Y$ is not met. The prompt gets the condition $Y$, and $a$ gets the line `default y`
>
> Every order leads to the same configurations. The order is chosen so that `depends on` can be used as often as possible, because it is easier to read. A symbol also comes after the symbols in its own `default` lines, because Kconfig does not allow a loop with them. This is even the case when the line is only a suggestion for the user. When no such order exists, the suggestion is left out with a warning.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             A
>             B
> constraints
>     A | B
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A"
>     depends on Root
>
> config B
>     bool "B" if A
>     default y
>     depends on Root
> ```

> ## Rule 1.2.3: Constraint on a Feature that Depends on its Parent
> Let $a => Y$ be a constraint, and let $a$ be always selected together with its parent $p$. This is the case for mandatory features, and for features that the constraints make mandatory (e.g., an or group with $a$ and $b$, and the constraint $b => a$).\
> Then the constraint is written at $p$, or at the first feature above it for which this is not the case.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             P
>                 mandatory
>                     M
>             B
> constraints
>     M => B
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config P
>     bool "P"
>     depends on Root
>     depends on B
>
> config M
>     bool
>     default y
>     depends on P
>
> config B
>     bool "B"
>     depends on Root
> ```

> ## Rule 1.2.4: Feature that is Always or Never Selected
> A solver finds the features that are selected in every valid configuration of the feature model, or in none.\
> - A feature that is always selected, or always together with its parent, is transformed like a mandatory feature (rule 1.1.3)
> - A feature that is never selected gets the line `depends on n`
>
> Constraints that are always met then, or that already follow from other constraints, are left out.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         mandatory
>             M
>         optional
>             B
>             C
> constraints
>     M => B
>     C => !M
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config M
>     bool
>     default y
>     depends on Root
>
> config B
>     bool
>     default y
>     depends on Root
>
> config C
>     bool "C"
>     depends on Root
>     depends on n
> ```

> ## Rule 1.2.5: Constraints that Want Opposite Things
> One constraint can switch a symbol $a$ on, while another one forbids it. Kconfig cannot fulfill both. Therefore, this situation must not occur.\
> The symbols are processed from the last to the first. When one clause of $a$ is $a | Y$ and another one is $!a | Z$, at least one of $Y$ and $Z$ has to be met. So the new clause $Y | Z$ is added and written at an earlier symbol with rule 1.2.2. The same is done for the feature above $a$, because $a$ can only be switched on when that one is selected.\
> A new clause is left out when it already follows from the others. This method is known as variable elimination (Davis and Putnam, 1960).\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             A
>             B
>             C
> constraints
>     A | B
>     B => C
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A"
>     depends on Root
>
> config C
>     bool "C" if A
>     default y
>     depends on Root
>
> config B
>     bool "B" if A
>     default y
>     depends on Root
>     depends on C
> ```
> $B$ is switched on when $A$ is not selected, but it depends on $C$. So the new clause `A | C` makes sure that $C$ is selected in this case.

> ## Rule 1.2.6: Constraints on the Features of a Group
> The features of an alternative group are decided together, because only one of them can be selected:
> - Every feature $a$ of the group gets a `depends on` for each clause that would not be met if $a$ was selected
> - When every feature of the group has a condition, all of them could be impossible at the same time. Then a new clause makes sure that at least one is possible, or that the feature above the group is not selected
>
> A choice with `optional` (cardinality `[0..1]`) can always be left empty by the user. When a constraint needs one of its features, the group is written without a choice, and its features exclude each other with `depends on`.

> ## Rule 1.2.7: Feature that Follows Others
> Sometimes the constraints leave no choice for a feature $a$: it is always switched on when it is not forbidden. The typical case is an equivalence $a <=> Y$.\
> Then the symbol of $a$ has no prompt, and gets the line `default y if Y`. The user cannot change it. On the way back, rule 2.2.6 creates the constraint $a <=> Y$ again.\
> When both sides of the equivalence are single features, the left one follows the right one. If $a$ is part of an alternative group, rule 1.2.6 is used instead.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             A
>             B
>             C
> constraints
>     A <=> B | C
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool
>     default y if B || C
>     depends on Root
>
> config B
>     bool "B"
>     depends on Root
>
> config C
>     bool "C"
>     depends on Root
> ```

> ## Rule 1.2.8: Constraints with Numbers and Texts
> UVL does not define the result of a comparison with a feature that is not selected. Here, a comparison is only met when all of its features are selected. So `N < 5` means `N & N < 5`.\
> A comparison is a part of a clause (rule 1.2.2), like a feature. If possible, the clause is written at a bool symbol, e.g., `depends on N=5`. Otherwise, it limits the value itself. Let $Y$ be the other parts of the clause:
> - Number: the symbol gets a `range`, with the condition that $Y$ is not met. Kconfig uses the first range whose condition is met, so the strictest one comes first
> - Text: the user cannot change the symbol when $Y$ is not met, and `default` sets the text
>
> When two limits contradict each other, a new clause makes sure that both are never needed at the same time (rule 1.2.5).\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         mandatory
>             Integer N
>             String S
>         optional
>             A
> constraints
>     N >= 1 & N <= 10
>     A => N > 5
>     S == 'text'
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config N
>     int "N"
>     range 1 10
>     default 0
>     depends on Root
>
> config S
>     string
>     default "text"
>     depends on Root
>
> config A
>     bool "A"
>     depends on Root
>     depends on N>5
> ```
> Rule 2.1.8 creates constraints for the `default` and `range` lines of Kconfig. When all constraints of a value only repeat its attributes `default` and `range`, the original lines are written. The attribute `range` without its constraints is ignored, because an attribute does not limit a value in UVL.\
> Kconfig cannot forbid a single value. If no bool symbol can react to it, the following is not possible. A warning is logged, and Kconfig allows some values that UVL forbids:
> - A number or text that must not have a value, e.g., `N != 5` or `S != 'a'`
> - Several areas, e.g., `N < 3 | N > 5` or `S == 'a' | S == 'b'`
> - A number that is smaller or larger than another one, e.g., `N < M`. `N <= M` and `N == M` are possible

## Metadata
Kconfig has no counterpart for some parts of a feature model, so the transformation adds helpers. The metadata tells the way back what an element was in UVL.

> ## Rule 1.3.1: Metadata (roundtrip)
> Metadata is a comment directly above a `config` or `choice` line. It starts with `# travart:`. Kconfig ignores it, so the file works with all Kconfig tools.
>
> |Comment|Above|Meaning|
> |  --------  |  -------  |  -------  |
> |`# travart: root`|`config`|The symbol is the root feature|
> |`# travart: alternative p`|`choice`|The choice is only a helper for an alternative group (or `[1..1]`) of the feature with the symbol `p`|
> |`# travart: [0..1] p`|`choice`|The choice is only a helper for a group with the cardinality `[0..1]` of the feature with the symbol `p`|
> |`# travart: or p`|`config`|The symbol belongs to an or group of the feature with the symbol `p` (rule 1.1.5)|
> |`# travart: [l..u] p`|`config`|The symbol belongs to a group with the cardinality `[l..u]` of the feature with the symbol `p` (rule 1.1.9)|
> |`# travart: feature f`|`config`|The feature as it is written in UVL, without the features below it, e.g., `Real Weight {cost 80}`|
> |`# travart: value c`|`config`|The symbol is only the value of a number or text. The symbol `c` switches it on (rule 1.1.8)|
> |`# travart: constraint t`|`config` of the root|A constraint that Kconfig cannot express, or only a part of it, as it is written in UVL, e.g., `A => sum(cost) < 6`|
>
> When $p$ has several or groups, or several groups with the same cardinality, the comments of the second group end with `2`, and so on, e.g., `# travart: or p 2`.\
> `p` is the name in Kconfig (rule 1.1.7). When the constraints already ensure that a group `[0..1]` is never empty, the comment is `alternative`.\
> Only ROUNDTRIP writes metadata, and only for models that were written in UVL. ONEWAY does not write it and ignores it when it reads a file.\
> E.g., the feature model:
> ```uvl
> features
>     Car
>         mandatory
>             Engine
>                 alternative
>                     Gas
>                     Electric
> ```
> is transformed with ROUNDTRIP to:
> ```kconfig
> # travart: root
> config Car
>     bool
>     default y
>
> config Engine
>     bool
>     default y
>     depends on Car
>
> # travart: alternative Engine
> choice
>     prompt "ALT_0_Engine"
>     depends on Engine
>
>     config Gas
>         bool "Gas"
>
>     config Electric
>         bool "Electric"
>
> endchoice
> ```
>
> For an or group, every symbol has a comment:
> ```kconfig
> # travart: or Radio
> config DAB
>     bool "DAB"
>     depends on Radio
>
> # travart: or Radio
> # travart: feature FM
> config FM
>     bool "FM" if DAB
>     default y
>     depends on Radio
> ```
>
> The comment with `feature` is only written when the symbol does not contain everything, so when the way back would create another feature without it. This is the case when:
> - The feature has another name in Kconfig, e.g., `My feature` or a number with two symbols
> - It has the type Real or Boolean, or a cardinality
> - It has attributes that Kconfig does not have, e.g., `cost`
> - The transformation had to change its prompt or default value because of a group or constraint. Then the feature often has no attributes, e.g., `# travart: feature FM` for the or group above
>
> E.g., the optional feature `Integer Doors {default 4, cost 80}` is transformed to:
> ```kconfig
> # travart: feature Integer Doors {default 4, cost 80}
> config DoorsCheck
>     bool "Doors"
>     depends on Car
>
> # travart: value DoorsCheck
> config Doors
>     int "Doors"
>     default 4
>     depends on DoorsCheck
> ```
> The comments with `constraint` are at the root, because a constraint belongs to the whole model. They have the names of the features in UVL, and not of the symbols. E.g., the constraints `A => B` and `A => sum(cost) < 6` of the feature model with the root `Car` are transformed to:
> ```kconfig
> # travart: root
> # travart: constraint A => sum(cost) < 6
> config Car
>     bool
>     default y
> ```
> The constraint `A => B` has no comment, because Kconfig can express it (rule 1.2.1). Kconfig does not check the constraints in the comments: a configuration of the Kconfig file can violate them.
>
> The way back is [rule 2.3.2](KconfigToUVL.md).
>
> With ROUNDTRIP, all constraints are written, and the attributes `hidden` and `visible` are not used. The way back from Kconfig creates them, but it also creates constraints with the same meaning.

## Not working
Lost with a warning in the log. With ROUNDTRIP, the way back restores the constraints (rule 1.3.1), but Kconfig does not check them:
- The cardinality of a feature (e.g., `A cardinality [1..3]`). Kconfig cannot create copies of a symbol, so it is written once. With ROUNDTRIP, the way back restores the cardinality
- The bounds of very large groups with a cardinality (rule 1.1.9)
- Constraints with Boolean attributes (e.g., `A.active => B`)
- Constraints with calculations, functions or Real features (e.g., `A => N + M > 3` or `A => sum(cost) < 6`), and values that Kconfig cannot forbid (rule 1.2.8)
- The value of a Real feature
- Negative numbers for a feature with the attribute `hex true`

Lost without a message:
- Attributes other than `prompt`, `visible`, `hidden` and `default`. With ROUNDTRIP, the way back restores all attributes, names and types. `mainmenu`, `visibleIf`, `imply`, `modules`, `ifBlock`, `named`, `undefined`, `undefinedSelect`, `dependsOn`, `select` and `optionalChoice` are only used by ROUNDTRIP for models that came from Kconfig

Other known problems:
- Very many constraints between the same features can need too many new clauses. After 10,000 combinations, no new ones are added, and some wrong configurations are possible. A warning is logged. None of the 1,291 test models reaches this limit
- A model without any valid configuration still has configurations in Kconfig. A warning is logged
- The prompt of the root, of mandatory features and of features that follow others is lost
