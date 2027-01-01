/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks when a choice or menu is there and whether it can be empty. The UVL
 * model must have the same number of configurations as the Kconfig file, not only
 * the same symbols in them. The way back must give the same model again.
 */
class KconfigChoiceTest {

    private static final String SYMBOLS = """
			config B
				bool "B"

			config C
				bool "C"

			""";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    private static FeatureModel toUvl(String kconfig) throws Exception {
        FeatureModel model = new KconfigModelRoundtripTransformer().transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    private static List<String> constraints(FeatureModel model) {
        return TraVarTUtils.getOwnConstraints(model).stream()
                .map(Object::toString)
                .sorted()
                .toList();
    }

    private static List<String> describe(KconfigModel model) {
        Stream<String> nodes = model.getNodes().stream()
                .map(n -> n.getClass().getSimpleName() + " " + n.getName()
                        + (n instanceof KconfigChoice choice && choice.isOptional() ? " optional" : "")
                        + " if " + n.getPromptCondition());
        Stream<String> dependencies = model.getInnerGraph().dependencies().entries().stream()
                .map(e -> e.getKey().getName() + " depends on " + e.getValue().getLeft());
        return Stream.concat(nodes, dependencies).sorted().toList();
    }

    private static void assertSameModel(String kconfig) throws Exception {
        FeatureModel uvl = toUvl(kconfig);
        Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
        Set<String> symbols = expected.stream().flatMap(Set::stream).collect(Collectors.toSet());
        List<String> actual = UvlConfigurations.of(uvl).stream()
                .map(c -> {
                    Set<String> onlySymbols = new TreeSet<>(c);
                    onlySymbols.retainAll(symbols);
                    return onlySymbols.toString();
                })
                .sorted()
                .toList();
        // A list, because a configuration must not occur twice
        assertEquals(expected.stream().map(Object::toString).sorted().toList(), actual, uvl::toString);

        KconfigModel back = new KconfigModelRoundtripTransformer().transform(uvl);
        assertEquals(describe(read(kconfig)), describe(back));
        assertEquals(describe(read(kconfig)), describe(read(new KconfigModelSerializer().serialize(back))));
    }

    private static String choice(String options, String optionsOfX, String optionsOfY) {
        return """
				choice CH
					bool "CH"
				%s
				config X
					bool "X"
				%s
				config Y
					bool "Y"
				%s
				endchoice

				""".formatted(options, optionsOfX, optionsOfY);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "\tdepends on B\n",
                "\tdepends on !B\n",
                "\tdepends on B || C\n",
                "\tdepends on B\n\tdepends on C\n",
                "\tdepends on !B\n\tdepends on C\n",
                "\tdepends on n\n"
            })
    void choiceIsThereIfItsConditionsAreMet(String options) throws Exception {
        assertSameModel(SYMBOLS + choice(options, "", ""));
        assertSameModel(SYMBOLS + choice(options + "\toptional\n", "", ""));
        assertSameModel(SYMBOLS + "menu \"M\"\n\n" + choice(options, "", "") + "endmenu\n");
        assertSameModel(SYMBOLS + "menu \"M\"\n\tdepends on C\n\n" + choice(options, "", "") + "endmenu\n");
        assertSameModel(SYMBOLS + "menu \"M\"\n\tdepends on B || C\n\n" + choice(options, "", "") + "endmenu\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\tdepends on B\n", "\tdepends on C\n", "\tdepends on B || !C\n", "\toptional\n"})
    void choiceIsEmptyIfNoSymbolIsAvailable(String options) throws Exception {
        assertSameModel(SYMBOLS + choice(options, "\tdepends on B\n", "\tdepends on C\n"));
        assertSameModel(SYMBOLS + choice(options, "\tdepends on B\n", "\tdepends on B\n"));
        assertSameModel(SYMBOLS + choice(options, "\tdepends on B\n", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\tdepends on B\n", "\tdepends on C\n", "\tdepends on B || !C\n", "\toptional\n"})
    void conditionsOfPrompts(String options) throws Exception {
        String choice = SYMBOLS + choice(options, "", "");
        assertSameModel(choice.replace("\"CH\"", "\"CH\" if B"));
        assertSameModel(choice.replace("\"CH\"", "\"CH\" if !B && C"));
        assertSameModel(choice.replace("\"X\"", "\"X\" if B"));
        assertSameModel(choice.replace("\"X\"", "\"X\" if B").replace("\"Y\"", "\"Y\" if C"));
    }

    /** Such a symbol is an extra option of the one before it. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "bool \"X2\"\n\tdepends on X",
                "bool\n\tdefault B\n\tdepends on X",
                "bool \"X2\" if X",
                "bool \"X2\"\n\tdepends on B && X\n\tdepends on C"
            })
    void symbolBelowAnotherSymbolIsNotPartOfTheChoice(String optionsOfX2) throws Exception {
        String below = "\nconfig X2\n\t" + optionsOfX2 + "\n\nconfig X3\n\tbool \"X3\"\n\tdepends on X2\n"
                + "\nconfig X4\n\tbool \"X4\"\n\tdepends on X\n";
        for (String options : List.of("", "\tdepends on B\n", "\toptional\n")) {
            String choice = choice(options, below, "\nconfig Y2\n\tbool \"Y2\"\n\tdepends on Y\n");
            assertSameModel(SYMBOLS + choice);
            assertSameModel(SYMBOLS + "menu \"M\"\n\tdepends on C\n\n" + choice + "endmenu\n");
            assertEquals(List.of("X", "Y"), membersOfChoice(read(choice)));
        }
    }

    /** The comment also depends on the symbol, so the next symbol is still below it. */
    @Test
    void commentBetweenSymbolsOfAChoice() throws Exception {
        String below = "\ncomment \"Text\"\n\tdepends on X\n\nconfig X2\n\tbool \"X2\"\n\tdepends on X\n";
        assertEquals(List.of("X", "Y"), membersOfChoice(read(choice("", below, ""))));
    }

    private static List<String> membersOfChoice(KconfigModel model) {
        return model.getNodes().stream()
                .filter(KconfigChoice.class::isInstance)
                .map(KconfigChoice.class::cast)
                .flatMap(c -> c.getContents().stream())
                .map(KconfigNode::getName)
                .sorted()
                .toList();
    }

    @Test
    void conditionIsOneEquivalence() throws Exception {
        assertEquals(List.of("CH <=> B | C"), constraints(toUvl(SYMBOLS + choice("\tdepends on B || C\n", "", ""))));
    }

    @Test
    void simpleConditionNeedsNoConstraint() throws Exception {
        assertEquals(List.of(), constraints(toUvl(SYMBOLS + choice("\tdepends on B\n", "", ""))));
        assertEquals(List.of(), constraints(toUvl(SYMBOLS + "menu \"M\"\n\n" + choice("", "", "") + "endmenu\n")));
    }

    @Test
    void optionalTristateChoiceSurvivesRoundTrip() throws Exception {
        String kconfig = """
				choice CH
					tristate "CH"
					optional

				config X
					tristate "X"

				config Y
					tristate "Y"

				endchoice
				""";
        assertEquals(
                describe(read(kconfig)), describe(new KconfigModelRoundtripTransformer().transform(toUvl(kconfig))));
    }

    /** At the symbol of the feature, a symbol of the choice as default value is a dependency loop. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "\tdefault Y\n",
                "\tdefault X if B\n\tdefault Y\n",
                "\tdefault Y\n\tdepends on B\n",
                "\tdefault Y\n\toptional\n"
            })
    void oneWayWritesTheDefaultAtTheChoice(String options) throws Exception {
        String kconfig = SYMBOLS + choice(options, "", "");
        FeatureModel uvl = new KconfigModelOneWayTransformer().transform(read(kconfig));
        KconfigModel back = new KconfigModelOneWayTransformer().transform(uvl);
        List<String> expected = options.lines()
                .map(String::strip)
                .filter(l -> l.startsWith("default "))
                .map(l -> l.substring("default ".length()))
                .toList();
        KconfigNode choice = back.getNodes().stream()
                .filter(KconfigChoice.class::isInstance)
                .findFirst()
                .orElseThrow();
        assertEquals(expected, choice.getDefaults());
        Set<String> symbols = Set.of("B", "C", "X", "Y");
        assertEquals(
                KconfigConfigurations.of(kconfig),
                KconfigConfigurations.of(new KconfigModelSerializer().serialize(back)).stream()
                        .map(c -> c.stream().filter(symbols::contains).collect(Collectors.toSet()))
                        .collect(Collectors.toSet()));
    }

    /** The user never sees this choice, so its symbols cannot be selected. */
    @Test
    void oneWayWritesTheDefaultOfAHiddenChoice() throws Exception {
        String kconfig = choice("\tdefault Y\n", "", "").replace("bool \"CH\"", "bool");
        var strategy = new KconfigModelOneWayTransformer();
        KconfigModel back = strategy.transform(strategy.transform(read(kconfig)));
        KconfigNode symbol = back.getNodes().stream()
                .filter(n -> n.getName().equals("CH"))
                .findFirst()
                .orElseThrow();
        assertEquals(List.of(), symbol.getDefaults());
    }

    /** Without a default value, Kconfig selects the first symbol of a choice. */
    @Test
    void symbolsOfAChoiceKeepTheirOrder() throws Exception {
        String kconfig = """
				config LATER
					bool "Uses two symbols before they are defined"
					depends on ZETA || BETA

				choice
					prompt "CH"

					config GAMMA
						bool "GAMMA"

					config ZETA
						bool "ZETA"
						depends on !OTHER

					config ALPHA
						bool "ALPHA"

					config BETA
						bool "BETA"

				endchoice

				config OTHER
					bool "OTHER"

				""";
        KconfigModelRoundtripTransformer roundtrip = new KconfigModelRoundtripTransformer();
        assertEquals(
                List.of("GAMMA", "ZETA", "ALPHA", "BETA"),
                choiceSymbols(roundtrip.transform(roundtrip.transform(read(kconfig)))));
        KconfigModelOneWayTransformer oneWay = new KconfigModelOneWayTransformer();
        assertEquals(
                List.of("GAMMA", "ZETA", "ALPHA", "BETA"),
                choiceSymbols(oneWay.transform(oneWay.transform(read(kconfig)))));
    }

    private static List<String> choiceSymbols(KconfigModel model) throws Exception {
        String written = new KconfigModelSerializer().serialize(model);
        String choice = written.substring(written.indexOf("choice\n"), written.indexOf("endchoice"));
        return choice.lines()
                .map(String::strip)
                .filter(l -> l.startsWith("config "))
                .map(l -> l.substring("config ".length()))
                .toList();
    }
}
