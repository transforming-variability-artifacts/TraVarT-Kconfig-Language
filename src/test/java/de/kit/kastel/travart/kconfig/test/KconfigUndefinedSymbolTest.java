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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.KconfigUndefinedSymbols;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A symbol that is used but not defined always has the value <code>n</code>.
 * ONEWAY replaces it, ROUNDTRIP keeps it as a feature that is never selected.
 * In all files here, the symbols FOO and BAR are not defined. Selecting them has no
 * effect, and the same is true for a symbol of a choice.
 */
class KconfigUndefinedSymbolTest {

    private static final Set<String> SYMBOLS = Set.of("A", "B", "C1", "C2", "X");
    private static final String X = "config X\n\tbool \"X\"\n\n";
    private static final String A = "config A\n\tbool \"A\"\n";

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    private static String write(FeatureModel model, IModelTransformer<KconfigModel> strategy) throws Exception {
        return new KconfigModelSerializer().serialize(strategy.transform(model));
    }

    /** Also writes the feature model to text and reads it again. */
    private static FeatureModel toUvl(String kconfig, IModelTransformer<KconfigModel> strategy) throws Exception {
        FeatureModel model = strategy.transform(read(kconfig));
        return new UVLDeserializer().deserialize(new UVLSerializer().serialize(model), UVLSerializer.UVL_FORMAT);
    }

    private static Set<Set<String>> onlySymbols(Set<Set<String>> configurations) {
        return configurations.stream()
                .map(c -> c.stream().filter(SYMBOLS::contains).collect(Collectors.toSet()))
                .collect(Collectors.toSet());
    }

    /** The words of all lines, sorted. The order of the definitions has no meaning. */
    private static List<String> lines(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    private static Stream<String> files() {
        String choice =
                "choice CH\n\tbool \"CH\"\n\nconfig C1\n\tbool \"C1\"\n\nconfig C2\n\tbool \"C2\"\n\nendchoice\n";
        return Stream.concat(
                // Conditions of a symbol
                Stream.of("FOO", "!FOO", "FOO || X", "FOO && X", "!FOO && X", "FOO || BAR", "!FOO || X", "!(FOO || !X)")
                        .map(c -> A + "\tdepends on " + c + "\n"),
                Stream.of(
                        // The symbols that depend on A have no effect either
                        A + "\tdepends on FOO\n\nconfig B\n\tbool \"B\"\n\tdepends on A || X\n",
                        "config B\n\tbool \"B\"\n\tdepends on A\n\n" + A + "\tdepends on FOO\n",
                        // Two conditions
                        A + "\tdepends on X\n\tdepends on !FOO\n",
                        // It has no effect when an undefined symbol is selected, or when it is the condition
                        A + "\tselect FOO\n",
                        A + "\tselect FOO\n\tselect BAR if X\n",
                        A + "\tselect FOO if X || !BAR\n\tselect B\n\nconfig B\n\tbool \"B\"\n",
                        A + "\tselect B if FOO\n\nconfig B\n\tbool\n",
                        A + "\tselect B if !FOO\n\nconfig B\n\tbool\n",
                        // Nor when a symbol of a choice is selected
                        A + "\tselect C2\n\n" + choice,
                        choice + "\n" + A + "\tselect C2 if X\n\tselect FOO\n",
                        A + "\tselect B\n\tselect C1 if !X || C2\n\nconfig B\n\tbool\n\n" + choice,
                        // But a symbol of a choice can select others and be a condition
                        choice.replace("\"C1\"\n", "\"C1\"\n\tselect B\n\tselect C2\n") + "\nconfig B\n\tbool\n",
                        A + "\tselect B if C2\n\nconfig B\n\tbool\n\n" + choice,
                        // Conditions of prompts and default values
                        "config A\n\tbool \"A\" if FOO\n",
                        "config A\n\tbool \"A\" if FOO || X\n",
                        "config A\n\tbool\n\tdefault FOO\n",
                        "config A\n\tbool\n\tdefault y if !FOO\n",
                        "config A\n\tbool\n\tdefault X\n\tdepends on FOO\n",
                        "config A\n\tbool \"A\" if BAR\n\tdefault X\n\tdepends on !FOO\n",
                        // Menus, blocks and choices
                        "menu \"M\"\n\tdepends on FOO\n\n" + A + "\nendmenu\n",
                        "menu \"M\"\n\tdepends on !FOO || X\n\n" + A + "\nendmenu\n",
                        "if FOO\n\n" + A + "\nendif\n",
                        "if X\n\nif !FOO\n\n" + A + "\nendif\n\nendif\n",
                        "if FOO || X\n\n" + choice + "\nendif\n",
                        choice.replace("\"CH\"\n", "\"CH\"\n\tdepends on FOO\n"),
                        choice.replace("\"CH\"\n", "\"CH\"\n\tdepends on !FOO && X\n"),
                        choice.replace("\"C1\"\n", "\"C1\"\n\tdepends on FOO\n"),
                        choice.replace("\"C1\"\n", "\"C1\"\n\tdepends on FOO\n")
                                .replace("\"C2\"\n", "\"C2\"\n\tdepends on FOO || BAR\n")));
    }

    @ParameterizedTest
    @MethodSource("files")
    void bothStrategiesKeepTheConfigurations(String file) throws Exception {
        String kconfig = X + file;
        Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            FeatureModel model = toUvl(kconfig, strategy);
            assertEquals(expected, onlySymbols(UvlConfigurations.of(model)), () -> kconfig + "\n" + model);
            assertEquals(expected.size(), UvlConfigurations.of(model).size());
            String back = write(model, strategy);
            assertEquals(expected, onlySymbols(KconfigConfigurations.of(back)), () -> kconfig + "\n" + back);
            assertFalse(back.contains("config FOO"), back);
        }
    }

    @ParameterizedTest
    @MethodSource("files")
    void roundTripWritesTheSameFile(String file) throws Exception {
        var strategy = new KconfigModelRoundtripTransformer();
        assertEquals(
                lines(X + file.replace("!(FOO || !X)", "!FOO && X")),
                lines(write(toUvl(X + file, strategy), strategy)).stream()
                        .map(l -> l.replace("!(FOO || !X)", "!FOO && X"))
                        .sorted()
                        .toList());
    }

    @Test
    void oneWayHasNoFeatureForTheSymbol() throws Exception {
        FeatureModel model =
                toUvl(X + A + "\tdepends on FOO || X\n\tselect BAR\n", new KconfigModelOneWayTransformer());
        assertNull(TraVarTUtils.getFeature(model, "FOO"));
        assertNull(TraVarTUtils.getFeature(model, "BAR"));
        assertEquals("X", TraVarTUtils.getFeature(model, "A").getParentFeature().getFeatureName());
        assertTrue(model.getOwnConstraints().isEmpty());
    }

    @Test
    void selectOfASymbolOfAChoiceCreatesNoConstraint() throws Exception {
        String kconfig = A + "\tselect C2 if X\n\n" + X
                + "choice CH\n\tbool \"CH\"\n\nconfig C1\n\tbool \"C1\"\n\nconfig C2\n\tbool \"C2\"\n\nendchoice\n";
        assertEquals(
                List.of("A selects C2, but C2 is a symbol of a choice"),
                KconfigUndefinedSymbols.findSelectsInChoices(read(kconfig).getInnerGraph()));
        assertTrue(toUvl(kconfig, new KconfigModelOneWayTransformer())
                .getOwnConstraints()
                .isEmpty());
        FeatureModel model = toUvl(kconfig, new KconfigModelRoundtripTransformer());
        assertTrue(model.getOwnConstraints().isEmpty());
        assertEquals("C2 if X", TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "A"), "undefinedSelect"));
    }

    @Test
    void roundTripMarksTheFeature() throws Exception {
        FeatureModel model = toUvl(A + "\tdepends on FOO\n", new KconfigModelRoundtripTransformer());
        assertEquals(true, TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "FOO"), "undefined"));
        assertEquals(model.getRootFeature(), TraVarTUtils.getFeature(model, "A").getParentFeature());
        assertEquals(Set.of(Set.of()), onlySymbols(UvlConfigurations.of(model)));
    }

    /** The other tests list the configurations, which is only possible for bool symbols. */
    @Test
    void tristateSymbol() throws Exception {
        String kconfig = X + "config A\n\ttristate \"A\"\n\tdepends on FOO\n\tselect BAR if X\n";
        var strategy = new KconfigModelRoundtripTransformer();
        assertEquals(lines(kconfig), lines(write(toUvl(kconfig, strategy), strategy)));
        assertTrue(TraVarTUtils.isHidden(
                TraVarTUtils.getFeature(toUvl(kconfig, new KconfigModelOneWayTransformer()), "A")));
    }

    /** The transformation must not change the model that was read. */
    @Test
    void oneWayKeepsTheModel() throws Exception {
        KconfigModel model = read(A + "\tdepends on FOO\n\tselect BAR\n");
        String before = new KconfigModelSerializer().serialize(model);
        new KconfigModelOneWayTransformer().transform(model);
        assertEquals(before, new KconfigModelSerializer().serialize(model));
    }

    /** There is no node for them yet, so they are the same as not defined. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void numberInACondition(boolean isDefinedFirst) throws Exception {
        String size = "config SIZE\n\tint \"Size\"\n\n";
        String symbol = A + "\tdepends on SIZE || X\n\n";
        FeatureModel model =
                toUvl(X + (isDefinedFirst ? size + symbol : symbol + size), new KconfigModelOneWayTransformer());
        assertEquals(Set.of(Set.of(), Set.of("X"), Set.of("X", "A")), onlySymbols(UvlConfigurations.of(model)));
    }

    /** <code>m</code> is a value and not an undefined symbol. */
    @ParameterizedTest
    @ValueSource(strings = {"depends on m", "depends on X && m", "select X if m"})
    void constantIsNotASymbol(String option) throws Exception {
        String kconfig = X + "config A\n\ttristate \"A\"\n\t" + option + "\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertNull(TraVarTUtils.getFeature(model, "m"));
        assertEquals(lines(kconfig), lines(write(model, strategy)));
    }
}
