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
2. ROUNDTRIP - The result can be transformed back. This is supported for models that come from Kconfig (Kconfig to UVL to Kconfig). A model that was written in UVL can only be transformed with ONEWAY.

For Kconfig to UVL, both strategies give the same result.

The transformations are rule-based. All rules are described with examples:
- [UVL to Kconfig](docs/UVLToKconfig.md)
- [Kconfig to UVL](docs/KconfigToUVL.md)

In short:

|UVL|Kconfig|
|--------|-------|
|Feature|`config` with `bool`|
|Attribute `prompt`|Text shown to the user, `bool "Text"`|
|Attribute `hidden`|Symbol without a prompt|
|Attribute `active`|`tristate`|
|Alternative group|`choice`|
|Or group|`choice` with additional symbols (from UVL), `choice` with `tristate` (from Kconfig)|
|Abstract feature with an optional group|`menu`|
|Constraint `A => B`|`depends on B` or `select B` at `A`|

Not everything can be transformed yet. Both documents have a section "Not working".

## Reader and Writer
Information about reading and writing Kconfig files can be found [here](docs/Parser.md).

## Tests
Information about the tests and the known defects can be found [here](docs/Tests.md).
