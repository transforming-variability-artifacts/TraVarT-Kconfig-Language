# Transformation from UVL feature model to Kconfig

The transformation from UVL to Kconfig (ONEWAY) is a two-step process:
1. Symbols and choices are created from the feature tree
2. Constraints are added to the symbols as `depends on`

The rules for the transformation are the following. For models that come from Kconfig, the way back (ROUNDTRIP) is described in [rule 2.3.1](KconfigToUVL.md).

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
> The attribute `default` becomes the `default` lines of the symbol, e.g., `default 'y if A; n'` becomes `default y if A` and `default n`.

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
> Then one choice with the name `ALT_i_p` is created. It depends on $p$ and contains the symbols of all features in $G$.\
> A group with the cardinality `[0..1]` is transformed in the same way, and the choice gets the line `optional`.\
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
> choice ALT_0_Root
>     bool "ALT_0_Root"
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
> Kconfig has no direct counterpart for an or group. A choice makes sure that at least one feature is selected, additional symbols allow more than one.\
> Let $G$ be the $i$-th or group of the feature $p$, starting with 0, and let $a_1$, $a_2$, ..., $a_n$ be the features in $G$.\
> Then the following elements are created:
> - a choice `CH_i_p` that depends on $p$ and contains the symbols of all $a_k$. The user selects the first feature here.
> - a symbol `CH_i_p_OPT` without a prompt. Every $a_k$ selects it, so it shows that the first feature was selected.
> - a symbol `OPT_a_k` for every $a_k$. The user selects all other features here.
>
> A feature $a_k$ is selected if $a_k$ or `OPT_a_k` is selected.\
> E.g., the feature model:
> ```uvl
> features
>     Root
>         or
>             A
>             B
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config CH_0_Root_OPT
>     bool
>     depends on n
>
> choice CH_0_Root
>     bool "CH_0_Root"
>     depends on Root
>
>     config A
>         bool "A"
>         select CH_0_Root_OPT
>
>     config B
>         bool "B"
>         select CH_0_Root_OPT
>
> endchoice
>
> config OPT_A
>     bool "A"
>     depends on !A
>     depends on CH_0_Root_OPT
>
> config OPT_B
>     bool "B"
>     depends on !B
>     depends on CH_0_Root_OPT
> ```

> ## Rule 1.2.1: Implication
> Let $C$ be a constraint $a => Y$, where $a$ is a feature and $Y$ is any expression.\
> Then the symbol of $a$ gets the line `depends on Y`.\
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
> Let $C$ be a constraint that does not have the form of rule 1.2.1.\
> Then $C$ is converted into negation normal form. When the result is a disjunction with at least one negated feature $!a$, it is read as $a => Y$, where $Y$ contains all other parts, and rule 1.2.1 is applied. Otherwise the constraint is lost.\
> E.g.:
>
> |Constraint|Read as|Result|
> |  --------  |  -------  |  -------  |
> |`!A \| !B`|`A => !B`|`A` gets `depends on !B`|
> |`A & B => C`|`A => !B \| C`|`A` gets `depends on !B \|\| C`|
> |`A \| B`|-|lost|

> ## Rule 1.2.3: Constraint with a Feature of an Or Group
> Let $a$ be a feature of an or group.\
> According to rule 1.1.5, there are two symbols for $a$. Therefore, $a$ is replaced with `a || OPT_a` on the right side of a `depends on`.\
> E.g., `C => A` becomes `depends on A || OPT_A` at the symbol of `C`.

## Not working
Lost without a message:
- Constraints that have no negated feature after rule 1.2.2 (e.g., `A | B`, `!A => B`), equivalences, and constraints with a single feature (e.g., `A`)
- Groups below a feature of an alternative group
- Group cardinalities other than `[0..1]` (e.g., `[1..2]`)
- Types: an Integer, Real or String feature becomes a bool symbol
- Attributes other than `prompt`, `visible`, `hidden` and `default`

Stops with an error:
- Constraints that depend on each other, e.g., `A => B` and `B => A` ("Dependency loop")
- Constraints with numbers, texts or attributes

Other known problems:
- A constraint on a mandatory feature (e.g., `M => B`) switches this feature off instead of its parent feature
- The prompt of the root and of mandatory features is lost
- Feature names with characters such as `+` or `-` are not valid in Kconfig
