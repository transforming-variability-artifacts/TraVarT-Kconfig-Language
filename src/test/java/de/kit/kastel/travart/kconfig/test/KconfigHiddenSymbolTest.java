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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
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
 * Checks symbols that the user cannot choose: they are on exactly if their
 * default value applies or if another symbol selects them. The same is true for a
 * prompt with a condition that is not met. The UVL model must
 * have the same number of configurations as the Kconfig file, and the way back
 * must give the same model again.
 */
class KconfigHiddenSymbolTest {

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
        // The released UVL library writes !(A) instead of !A
        return TraVarTUtils.getOwnConstraints(model).stream()
                .map(c -> c.toString().replaceAll("!\\((\\w+)\\)", "!$1"))
                .sorted()
                .toList();
    }

    private static List<String> describe(KconfigModel model) {
        Stream<String> nodes = model.getNodes().stream()
                .map(n -> n.getClass().getSimpleName() + " " + n.getName() + " prompt " + n.getPrompt() + " if "
                        + n.getPromptCondition() + " default " + n.getDefaults());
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

    private static String hidden(String options) {
        return "config H\n\tbool\n" + options + "\nconfig X\n\tbool \"X\"\n\tdepends on H\n\n";
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "\tdefault y\n",
                "\tdefault n\n",
                "\tdefault B\n",
                "\tdefault !B\n",
                "\tdefault y if B\n",
                "\tdefault y if B && !C\n",
                "\tdefault n if B\n\tdefault y\n",
                "\tdefault B if C\n\tdefault !B\n",
                "\tdefault y if B\n\tdefault C\n\tdefault y\n",
                "\tdefault (B || C) && !(B && C)\n",
                "\tdefault UNDEFINED\n",
                "\tdefault y if !UNDEFINED\n"
            })
    void defaultDecides(String options) throws Exception {
        assertSameModel(SYMBOLS + hidden(options));
        assertSameModel(SYMBOLS + hidden("\tdepends on B\n" + options));
        assertSameModel(SYMBOLS + hidden("\tdepends on B || C\n" + options));
        assertSameModel(SYMBOLS + hidden("\tdepends on B\n\tdepends on !C\n" + options));
        assertSameModel(SYMBOLS + "menu \"M\"\n\n" + hidden(options) + "endmenu\n");
        assertSameModel(SYMBOLS + "menu \"M\"\n\tdepends on C\n\n" + hidden(options) + "endmenu\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\tdefault y if C\n", "\tdefault n if C\n\tdefault B\n"})
    void selectDecides(String options) throws Exception {
        String selecting = """
				config S
					bool "S"
					select H

				config T
					bool "T"
					depends on C
					select H if !B

				""";
        assertSameModel(SYMBOLS + hidden(options) + selecting);
    }

    @Test
    void hiddenSymbolsCanSelectEachOther() throws Exception {
        assertSameModel(SYMBOLS + hidden("") + """
				config G
					bool
					default y if B && C
					select H

				""");
    }

    @Test
    void symbolThatDependsOnNoIsOnlySelected() throws Exception {
        assertSameModel(SYMBOLS + "config H\n\tbool \"H\"\n\tdefault y\n\tdepends on n\n");
    }

    @Test
    void defaultOfSymbolWithPromptChangesNoConfiguration() throws Exception {
        assertSameModel(SYMBOLS + "config P\n\tbool \"P\"\n\tdefault y if B\n\tdefault C\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\tdefault y\n", "\tdefault y if C\n", "\tdefault n if C\n\tdefault !B\n"})
    void conditionOfPrompt(String options) throws Exception {
        String selecting = "config S\n\tbool \"S\"\n\tselect H\n\n";
        for (String condition : List.of("B", "!B", "B && !C", "!(B && C)", "B || C", "UNDEFINED", "!UNDEFINED")) {
            String symbol = "config H\n\tbool \"H\" if " + condition + "\n" + options;
            assertSameModel(SYMBOLS + symbol);
            assertSameModel(SYMBOLS + symbol + "\n" + selecting);
            assertSameModel(SYMBOLS + symbol + "\tdepends on C\n");
            assertSameModel(SYMBOLS + symbol + "\tdepends on B || C\n");
            assertSameModel(SYMBOLS + "menu \"M\"\n\tdepends on C\n\n" + symbol + "\nendmenu\n");
        }
    }

    @Test
    void conditionOfPromptIsOneConstraint() throws Exception {
        String symbol = "config H\n\tbool \"H\" if B\n";
        assertEquals(List.of("!B => !H"), constraints(toUvl(SYMBOLS + symbol)));
        assertEquals(List.of("!B => H"), constraints(toUvl(SYMBOLS + symbol + "\tdefault y\n")));
        assertEquals(
                1, constraints(toUvl(SYMBOLS + symbol + "\tdefault y if C\n")).size());
        assertEquals(
                describe(read(SYMBOLS + symbol)), describe(read(SYMBOLS + "config H\n\tbool\n\tprompt \"H\" if B\n")));
    }

    @Test
    void unsupportedConditionOfPromptIsAnError() throws Exception {
        KconfigModel model = read(SYMBOLS + "config H\n\tbool \"H\" if B<C\n");
        assertThrows(IllegalStateException.class, () -> new KconfigModelRoundtripTransformer().transform(model));
    }

    /** The constraint of the first symbol also contains the second one. */
    @Test
    void conditionsOfSeveralPrompts() throws Exception {
        assertSameModel(SYMBOLS + """
				config G
					bool "G" if B

				config H
					bool "H" if B
					default G

				""");
    }

    @Test
    void conditionOfPromptIsKeptInOneWayTransformation() throws Exception {
        String kconfig = SYMBOLS + "config H\n\tbool \"H\" if B\n\tdefault y\n";
        String back =
                new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(toUvl(kconfig)));
        assertEquals(
                KconfigConfigurations.of(kconfig),
                KconfigConfigurations.of(back).stream()
                        .map(c -> c.stream()
                                .filter(s -> !s.equals("Kconfig_Root"))
                                .collect(Collectors.toSet()))
                        .collect(Collectors.toSet()));
        assertTrue(back.contains("\tbool \"H\" if B\n"));
    }

    @Test
    void hiddenSymbolInChoiceIsNeverSelected() throws Exception {
        assertSameModel(SYMBOLS + """
				choice CH
					bool "CH"
					default Y

					config X
						bool
						default y

					config Y
						bool "Y"
						depends on B

				endchoice

				""");
    }

    @Test
    void alwaysSelectedSymbolIsMandatory() throws Exception {
        assertEquals(List.of(), constraints(toUvl(SYMBOLS + hidden("\tdefault y\n"))));
        assertEquals(List.of(), constraints(toUvl(SYMBOLS + hidden("\tdepends on B\n\tdefault y\n"))));
    }

    @Test
    void conditionIsOneEquivalence() throws Exception {
        assertEquals(List.of("H <=> B"), constraints(toUvl(SYMBOLS + hidden("\tdefault y if B\n"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"def_bool y", "def_bool y if B", "def_tristate m", "def_tristate y"})
    void typeAndDefaultInOneLine(String line) throws Exception {
        String type = line.startsWith("def_bool") ? "bool" : "tristate";
        String value = line.substring(line.indexOf(' ') + 1);
        String separate = SYMBOLS + "config H\n\t%s\n\tdefault %s\n".formatted(type, value);
        assertEquals(describe(read(separate)), describe(read(SYMBOLS + "config H\n\t" + line + "\n")));
        assertEquals(
                describe(read(separate)), describe(new KconfigModelRoundtripTransformer().transform(toUvl(separate))));
    }

    /** Another symbol can select it, but this is an error in the file. */
    @Test
    void symbolThatIsNeverThereKeepsItsLines() throws Exception {
        String kconfig =
                SYMBOLS + "config H\n\tbool\n\tdefault y\n\tdepends on n\n\nconfig S\n\tbool \"S\"\n\tselect H\n";
        assertEquals(List.of("!H", "S => H"), constraints(toUvl(kconfig)));
        assertEquals(
                describe(read(kconfig)), describe(new KconfigModelRoundtripTransformer().transform(toUvl(kconfig))));
    }

    /** The value of a symbol with a prompt is only a suggestion, so it does not have to be understood. */
    @Test
    void unusualDefaultIsKept() throws Exception {
        String kconfig = SYMBOLS + "config P\n\tbool \"P\"\n\tdefault y if B=y || C!=m\n";
        KconfigModel back = new KconfigModelRoundtripTransformer().transform(toUvl(kconfig));
        assertEquals(describe(read(kconfig)), describe(back));
        assertTrue(new KconfigModelSerializer().serialize(back).contains("\tdefault y if B=y || C!=m\n"));
    }
}
