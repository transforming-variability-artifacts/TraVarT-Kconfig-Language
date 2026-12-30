# Kconfig plugin for TraVarT

[![DOI](https://zenodo.org/badge/844437079.svg)](https://doi.org/10.5281/zenodo.18508035)

This plugin for the [TraVarT](https://github.com/transforming-variability-artifacts/TraVarT) ecosystem transforms UVL feature models to Kconfig files and Kconfig files to UVL feature models.
It started as an adaptation of [Kfeature](https://codeberg.org/6b6279/Kfeature). The grammar for Kconfig files is based on [kconfig-g](https://code.google.com/archive/p/kconfig-g/) by Steven She.

## Getting Started
The project is built with Maven and uses JDK 21.\
The plugin needs `travart-core` in the local Maven repository. If it is not there, clone [TraVarT](https://github.com/transforming-variability-artifacts/TraVarT) and run `mvn install` there first.\
To check the installation, run `mvn verify` in the project root. Skipped tests are expected: they show known defects.

The entry point into the code is the class `KconfigPluginImpl`. From there, you get access to the transformer, the serializer and the deserializer.
- `KconfigModelTransformer` transforms a UVL feature model to a Kconfig model and back
- `KconfigModelSerializer` writes a Kconfig model as text
- `KconfigModelDeserializer` reads a Kconfig file and creates a Kconfig model
- `KconfigModel` is the Kconfig model: a graph with symbols, choices and menus as nodes, and `depends on` and `select` as edges

## Transformations
The transformation has two parts:
1. UVL to Kconfig
2. Kconfig to UVL

There are also two strategies:
1. ONEWAY - The result can be used on its own in the target language.
2. ROUNDTRIP - The result can be transformed back. For a model that comes from Kconfig, the way back writes the same file again (Kconfig to UVL to Kconfig). For a model that was written in UVL, the way back keeps the configurations, the features with their attributes, the constraints that Kconfig cannot express, and most of the structure (UVL to Kconfig to UVL). For this, the Kconfig file contains comments with [metadata](docs/UVLToKconfig.md#metadata). The result can have additional constraints that only repeat an or group or a group with a cardinality. They do not change the configurations. The transformation does not remove them, because that is the task of an optimizer (`IModelOptimizer` in TraVarT core).

For Kconfig to UVL, both strategies keep the same configurations. The result of ROUNDTRIP has additional attributes and features that the way back needs.

The transformations are rule-based. All rules are described with examples:
- [UVL to Kconfig](docs/UVLToKconfig.md)
- [Kconfig to UVL](docs/KconfigToUVL.md)

In short:

|UVL|Kconfig|
|--------|-------|
|Feature|`config` with `bool`. In its name, characters that Kconfig does not allow are replaced by `_`|
|Attribute `prompt`|Text shown to the user, `bool "Text"`|
|Attribute `hidden`|Symbol without a prompt|
|Attribute `active`|`tristate` (only with ROUNDTRIP)|
|Feature `A_MODULE` with the attribute `module`|Value `m` of the `tristate` symbol `A` (from Kconfig)|
|Integer and String feature|`int`, `hex` and `string`, with the attributes `range` and `hex` . A feature that can be left out also gets a bool symbol such as `NCheck`, which switches the value on (only with ONEWAY)|
|Attribute `named`|Choice with a name (only with ROUNDTRIP). Without it, the feature has the prompt as name|
|Attribute `ifBlock`|`if` block around the element (only with ROUNDTRIP, ONEWAY uses `depends on`)|
|Attribute `undefined`|Symbol that is used but not defined, its value is always `n` (only with ROUNDTRIP, ONEWAY replaces it by `n`)|
|Attribute `undefinedSelect`|`select` that has no effect, because the symbol is not defined or belongs to a `choice` (only with ROUNDTRIP, ONEWAY leaves it out)|
|Group cardinality `[0..n]`|`choice` with `tristate` in a file that defines `MODULES` (from Kconfig). With ROUNDTRIP, the attribute `optionalChoice` stores whether it is `optional`|
|Attributes `dependsOn` and `select`|Conditions with the value `m` or a comparison with a `tristate` symbol, e.g., `depends on A!=y` (only with ROUNDTRIP)|
|Constraint `A => N & N == 5`|`depends on N=5` at `A`|
|Alternative group|`choice`|
|Other group cardinalities, e.g., `[1..2]`|`bool` symbols with conditions for the lower and upper bound (from UVL)|
|Or group|`bool` symbols, one of them is switched on if no other is (from UVL)|
|Abstract feature with an optional group|`menu`|
|Mandatory feature|`default y` without a prompt|
|Constraint `A => B`|`depends on B` or `select B` at `A`|
|Constraint `A \| B`|`B` is switched on if `A` is not selected|
|Constraint `A <=> B`|`A` has no prompt and follows `B` with `default y if B`|

### How Constraints are Written to Kconfig
In UVL, a constraint forbids configurations. Kconfig cannot do this: a symbol can only react to other symbols, with `depends on` or a default value. In addition, two symbols must not depend on each other. Therefore, the transformation writes the constraints in a fixed order:

1. **Split:** all constraints are split into simple parts, e.g., `A | B` or `!A | C`. At least one side of each part has to be met.
2. **Order:** all features get a fixed order. Each part is written at the feature that comes last, so a feature only reacts to earlier ones, and there are no loops. Either the feature depends on the others, or it is switched on when they are not selected.
3. **Pass on:** sometimes one part switches a feature on, while another one forbids it. Then both are combined to a new condition for the earlier features, so that this never happens.

For example, with the constraints `A | B` and `B => C`:

|Order|Feature|In Kconfig|Reason|
|--------|-------|-------|-------|
|1|`A`|`bool "A"`|free choice|
|2|`C`|`bool "C" if A` and `default y`|passed on from `B`: without `A`, `B` is needed, and `B` needs `C`|
|3|`B`|`bool "B" if A`, `default y` and `depends on C`|the two constraints|

So the Kconfig file allows **exactly the same configurations** as the feature model, and the same number of them. The tests check this with random models. The method is known as variable elimination (Davis and Putnam, 1960).

Some symbols therefore have conditions that are not written in the feature model. They follow from its constraints. The details are described in the rules 1.2.1 to 1.2.8 of [UVL to Kconfig](docs/UVLToKconfig.md).

### Limits
Not everything can be transformed yet. With very many constraints between the same features, the number of new conditions is limited. Then some wrong configurations are possible, and a warning is logged. Both documents have a section "Not working".

## Reader and Writer
Information about reading and writing Kconfig files can be found [here](docs/Parser.md).

## Tests
Information about the tests and the known defects can be found [here](docs/Tests.md).

## Contributors

Information about the contributors can be found [here](CONTRIBUTORS.md).
