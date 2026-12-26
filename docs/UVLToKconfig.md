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
> Kconfig has no direct counterpart for an or group.\
> Let $G$ be an or group of the feature $p$, and let $a_1$, $a_2$, ..., $a_n$ be the features in $G$.\
> Then every symbol depends on $p$, as in an optional group. For one symbol $a_k$, the prompt gets a condition: the user can only change it if another symbol of $G$ is selected. Otherwise, `default y` switches it on. So at least one feature of $G$ is always selected.\
> $a_k$ is the last feature of $G$ that has no condition from a constraint, or simply the last possible one if there is none. If $G$ contains only one feature, rule 1.1.3 is applied.\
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
>
> config A1
>     bool "A1"
>     depends on A
> ```

> ## Rule 1.2.1: Implication
> Let $C$ be a constraint $a => Y$, where $a$ is a feature and $Y$ is any expression.\
> Then the symbol of $a$ gets the line `depends on Y`. The rules 1.2.3 to 1.2.6 describe the exceptions.\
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
> - A feature that is always selected, or always together with its parent, is transformed like a mandatory feature (rule 1.1.3). Constraints on a feature that is always selected are left out
> - A feature that is never selected gets the line `depends on n`
>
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
>     depends on !M
> ```

> ## Rule 1.2.5: Features that Depend on Each Other
> In Kconfig, two symbols must not depend on each other, also not with other symbols in between. When `depends on` would lead to this, the constraint is written at the other feature:
> - $a => b$: $b$ is switched on when $a$ is selected. The prompt of $b$ gets the condition `!a`, and $b$ gets the line `default y`. The same is done for the features above $b$ and for the conditions of $b$. When $b$ is part of an alternative group, all other features of the group get `depends on !a` instead
> - $a => !b$: $b$ gets the line `depends on !a`
>
> E.g., the feature model:
> ```uvl
> features
>     Root
>         optional
>             A
>             B
> constraints
>     A => B
>     B => A
> ```
> is transformed to:
> ```kconfig
> config Root
>     bool
>     default y
>
> config A
>     bool "A" if !B
>     default y
>     depends on Root
>     depends on B
>
> config B
>     bool "B"
>     depends on Root
> ```
> `A => B` becomes `depends on B`, so `B => A` cannot be written in the same way.

> ## Rule 1.2.6: Group in which Every Feature has a Condition
> Let $G$ be an alternative or or group below $p$, and let every feature of $G$ have a condition from a constraint. When none of the conditions is met, no feature of $G$ can be selected.\
> Then $p$ gets a `depends on` that contains the conditions of all features, combined with `||`.\
> E.g., with the constraints `A => C` and `B => D` for an alternative group with `A` and `B` below `P`, the symbol of `P` gets the line `depends on C || D`.

## Not working
Lost without a message:
- Constraints that have no negated feature after rule 1.2.2 (e.g., `A | B`, `!A => B`), equivalences, and constraints with a single feature (e.g., `A`)
- Group cardinalities other than `[0..1]` (e.g., `[1..2]`)
- Types: an Integer, Real or String feature becomes a bool symbol
- Attributes other than `prompt`, `visible`, `hidden` and `default`

Stops with an error:
- Features that depend on each other because of a constraint with more than one feature on the right side, e.g., `A => B | C` and `B => A | C` ("Dependency loop")
- Constraints with numbers, texts or attributes

Other known problems:
- An alternative or or group can be empty when the feature above it is always selected and all of its features have a condition from a constraint
- The prompt of the root and of mandatory features is lost
- Feature names with characters such as `+` or `-` are not valid in Kconfig
