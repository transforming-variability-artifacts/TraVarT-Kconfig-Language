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
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The values <code>n</code>, <code>m</code> and <code>y</code> of tristate
 * symbols.
 */
class KconfigModuleTest {

    private static final String MODULES = "config MODULES\n\tbool \"Modules\"\n\n";

    /** Also writes the feature model to text and reads it again. */
    static FeatureModel toUvl(String kconfig, IModelTransformer<KconfigModel> strategy) throws Exception {
        KconfigModel model = new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
        return new UVLDeserializer()
                .deserialize(new UVLSerializer().serialize(strategy.transform(model)), UVLSerializer.UVL_FORMAT);
    }

    /** The lines are sorted, because the writer can change the order of the symbols. */
    private static List<String> lines(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    /** One letter for the value of each symbol, for example <code>ymn</code>. */
    private static String configurations(FeatureModel model, List<String> symbols) {
        Set<Set<String>> configurations = UvlConfigurations.of(model);
        return configurations.stream()
                .map(c -> symbols.stream()
                        .map(s -> !c.contains(s) ? "n" : c.contains(s + "_MODULE") ? "m" : "y")
                        .collect(Collectors.joining()))
                .sorted()
                .collect(Collectors.joining(" "));
    }

    /**
     * Kconfig files and their configurations. The first letter is the value of
     * MODULES, the others are the symbols A, B and C. They were created with
     * <code>kconfiglib</code>, an independent implementation of Kconfig.
     */
    private static Stream<Arguments> files() {
        return Stream.of(
                Arguments.of("config A\n\ttristate \"A\"", "nn ny ym yn yy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A",
                        "nnn nyn nyy ymm ymn ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\tbool \"B\"\n\tdepends on A",
                        "nnn nyn nyy ymn ymy ynn yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on !A",
                        "nnn nny nyn ymm ymn ynm ynn yny yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\tbool \"B\"\n\tdepends on !A",
                        "nnn nny nyn ymn ymy ynn yny yyn"),
                // The usual way to forbid B=y with A=m
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A || !A",
                        "nnn nny nyn nyy ymm ymn ynm ynn yny yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on MODULES",
                        "nnn nyn ymm ymn ymy ynm ynn yny yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tdepends on A\n\nconfig B\n\ttristate \"B\"\n\nendmenu",
                        "nnn nyn nyy ymm ymn ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nif A\n\nconfig B\n\ttristate \"B\"\n\nendif",
                        "nnn nyn nyy ymm ymn ynn yym yyn yyy"),
                // select also switches to y
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\tselect B\n\nconfig B\n\ttristate \"B\"",
                        "nnn nny nyy ymm ymy ynm ynn yny yyy"),
                Arguments.of(
                        "config A\n\tbool \"A\"\n\tselect B\n\nconfig B\n\ttristate \"B\"",
                        "nnn nny nyy ynm ynn yny yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\tselect B\n\nconfig B\n\tbool \"B\"",
                        "nnn nny nyy ymy ynn yny yyy"),
                Arguments.of("config A\n\ttristate \"A\"\n\tselect B\n\nconfig B\n\ttristate", "nnn nyy ymm ynn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\tselect B if MODULES\n\nconfig B\n\ttristate \"B\"",
                        "nnn nny nyn nyy ymm ymy ynm ynn yny yyy"),
                // The condition of A limits its select
                Arguments.of(
                        "config B\n\ttristate \"B\"\n\nconfig A\n\tbool \"A\"\n\tdepends on B\n\tselect C\n\nconfig C\n\ttristate",
                        "nnnn nnyn nyyy ynmn ynnn ynyn yymm yyyy"),
                // Without a user, the default value decides
                Arguments.of("config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault A", "nnn nyy ymm ynn yyy"),
                Arguments.of("config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault !A", "nny nyn ymm yny yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault y if A", "nnn nyy ymm ynn yyy"),
                Arguments.of("config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault m", "nny nyy ymm ynm yym"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault m if A\n\tdefault y",
                        "nny nyy ymm yny yym"),
                Arguments.of("config A\n\ttristate \"A\"\n\nconfig B\n\tbool\n\tdefault A", "nnn nyy ymy ynn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault y\n\tdepends on A",
                        "nnn nyy ymm ynn yyy"),
                // The condition of a prompt also limits the user
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\" if A",
                        "nnn nyn nyy ymm ymn ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\" if A\n\tdefault y",
                        "nny nyn nyy ymm ymn yny yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\" if !A\n\tdefault m",
                        "nnn nny nyy ymm ymn ynm ynn yny yym"),
                // The constant m
                Arguments.of("config A\n\ttristate \"A\"\n\tdepends on m", "nn ym yn"),
                Arguments.of("config A\n\ttristate \"A\"\n\tdepends on !m", "nn ny ym yn"),
                Arguments.of("config A\n\ttristate \"A\"\n\tdepends on m && !MODULES", "nn yn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A || m",
                        "nnn nyn nyy ymm ymn ynm ynn yym yyn yyy"),
                Arguments.of("config A\n\tbool \"A\"\n\tdepends on m", "nn yn yy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tselect A if m",
                        "nnn nny nyn nyy ymm ymn ymy ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault y if m", "nnn nyn ymm ynm yym"),
                // Comparisons, their result is never m
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A=y",
                        "nnn nyn nyy ymn ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A!=y",
                        "nnn nny nyn ymm ymn ymy ynm ynn yny yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A=m",
                        "nnn nyn ymm ymn ymy ynn yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A!=m",
                        "nnn nny nyn nyy ymn ynm ynn yny yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A=n",
                        "nnn nny nyn ymn ynm ynn yny yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A!=n",
                        "nnn nyn nyy ymm ymn ymy ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on y=A",
                        "nnn nyn nyy ymn ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A=2",
                        "nnn nyn nyy ymn ynn yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on !(A=m) || A=y",
                        "nnn nny nyn nyy ymn ynm ynn yny yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A || A=n",
                        "nnn nny nyn nyy ymm ymn ynm ynn yny yym yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\tbool \"C\"\n\tdepends on A=B",
                        "nnnn nnny nnyn nynn nyyn nyyy ymmn ymmy ymnn ymyn ynmn ynnn ynny ynyn yymn yynn yyyn yyyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\tdepends on B!=A",
                        "nnnn nnyn nnyy nynn nyny nyyn ymnn ymny ymyn ymyy ynnn ynyn ynyy yynn yyny yyyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\" if A=m",
                        "nnn nyn ymm ymn ymy ynn yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault m if A=y",
                        "nnn nyy ymn ynn yym"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault A!=n", "nnn nyy ymy ynn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tselect C if A=m\n\nconfig C\n\ttristate \"C\"",
                        "nnnn nnny nnyn nnyy nynn nyny nyyn nyyy ymmm ymmy ymnm ymnn ymny ymyy ynmm ynmn ynmy ynnm ynnn ynny ynym ynyn ynyy yymm yymn yymy yynm yynn yyny yyym yyyn yyyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nif A!=m\n\nconfig B\n\tbool \"B\"\n\nendif",
                        "nnn nny nyn nyy ymn ynn yny yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tdepends on A=m\n\nconfig B\n\ttristate \"B\"\n\nendmenu",
                        "nnn nyn ymm ymn ymy ynn yyn"),
                // Not possible, so select is an error
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate\n\tdefault y\n\tdepends on A!=A\n\nconfig C\n\tbool \"C\"\n\tselect B",
                        "nnnn nynn ymnn ynnn yynn"),
                // One symbol of a choice is y, or any number of them is m
                Arguments.of(
                        "choice\n\tprompt \"Choice\"\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\ttristate \"C\"\n\nendchoice",
                        "nny nyn ymm ymn ynm ynn yny yyn"),
                Arguments.of(
                        "choice\n\tprompt \"Choice\"\n\toptional\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\ttristate \"C\"\n\nendchoice",
                        "nnn nny nyn ymm ymn ynm ynn yny yyn"),
                // The choice cannot be y if its condition is m
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nchoice\n\tprompt \"Choice\"\n\tdepends on A\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\ttristate \"C\"\n\nendchoice",
                        "nnnn nyny nyyn ymmm ymmn ymnm ymnn ynnn yymm yymn yynm yynn yyny yyyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A\n\nconfig C\n\ttristate \"C\"\n\nendchoice",
                        "nnny nyny nyyn ymmm ymmn ymnm ymnn ymny ynnm ynnn ynny yymm yymn yynm yynn yyny yyyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nif A=m\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\ttristate \"C\"\n\nendchoice\n\nendif",
                        "nnnn nynn ymmm ymmn ymnm ymnn ymny ymyn ynnn yynn"),
                // A bool symbol is only possible if the choice is y
                Arguments.of(
                        "choice\n\ttristate \"Choice\"\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice",
                        "nny nyn ymn ynn yny yyn"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nchoice\n\ttristate \"Choice\"\n\tdepends on A\n\nconfig B\n\ttristate \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice",
                        "nnnn nyny nyyn ymmn ymnn ynnn yymn yynn yyny yyyn"),
                // A symbol of a choice can select others
                Arguments.of(
                        "config A\n\ttristate\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\ttristate \"B\"\n\tselect A\n\nconfig C\n\ttristate \"C\"\n\nendchoice",
                        "nnny nyyn ymmm ymmn ynnm ynnn ynny yyyn"));
    }

    @ParameterizedTest
    @MethodSource("files")
    void bothStrategiesHaveTheSameConfigurations(String file, String expected) throws Exception {
        assertConfigurations(expected, file);
    }

    /** @param file a Kconfig file without the symbol MODULES, which is added */
    static void assertConfigurations(String expected, String file) throws Exception {
        List<String> symbols = Stream.of("MODULES", "A", "B", "C")
                .filter(s -> (MODULES + file).contains("config " + s + "\n"))
                .toList();
        for (IModelTransformer<KconfigModel> strategy :
                List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
            assertEquals(expected, configurations(toUvl(MODULES + file, strategy), symbols), file);
        }
    }

    @ParameterizedTest
    @MethodSource("files")
    void roundTripWritesTheSameFile(String file, String configurations) throws Exception {
        assertSameFile(file);
    }

    static void assertSameFile(String file) throws Exception {
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        KconfigModel back = strategy.transform(toUvl(MODULES + file, strategy));
        // All comparisons are written in the same way
        String expected = file.replace("y=A", "A=y").replace("A=2", "A=y").replace("!(A=m)", "A!=m");
        assertEquals(lines(MODULES + expected), lines(new KconfigModelSerializer().serialize(back)));
    }

    /** Kconfig only allows m if the symbol MODULES exists and is selected. */
    @Test
    void thereIsNoModuleWithoutTheSymbolModules() throws Exception {
        String kconfig = "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertNull(TraVarTUtils.getFeature(model, "A_MODULE"));
        assertEquals("nn yn yy", configurations(model, List.of("A", "B")));
        assertEquals(lines(kconfig), lines(new KconfigModelSerializer().serialize(strategy.transform(model))));
    }

    @Test
    void nameThatIsAlreadyUsed() throws Exception {
        String kconfig = MODULES + "config A\n\ttristate \"A\"\n\nconfig A_MODULE\n\tbool \"Other\"\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertNotNull(TraVarTUtils.getFeature(model, "A_MODULE_"));
        assertEquals(lines(kconfig), lines(new KconfigModelSerializer().serialize(strategy.transform(model))));
    }

    /** The symbol can have another name if it has one of these lines. A symbol with the name MODULES has no meaning then. */
    @ParameterizedTest
    @ValueSource(strings = {"modules", "option modules"})
    void anotherSymbolAllowsModules(String option) throws Exception {
        String kconfig = "config LOADABLE\n\tbool \"Loadable\"\n\t" + option
                + "\n\nconfig MODULES\n\tbool \"Other\"\n\nconfig A\n\ttristate \"A\"\n\tdepends on m\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertEquals(option, TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "LOADABLE"), "modules"));
        assertEquals("nnn nyn ynm ynn yym yyn", configurations(model, List.of("LOADABLE", "MODULES", "A")));
        assertEquals(
                "nnn nyn ynm ynn yym yyn",
                configurations(
                        toUvl(kconfig, new KconfigModelOneWayTransformer()), List.of("LOADABLE", "MODULES", "A")));
        assertEquals(lines(kconfig), lines(new KconfigModelSerializer().serialize(strategy.transform(model))));
    }

    /** Without MODULES, a tristate choice is the same as a bool choice. */
    @ParameterizedTest
    @CsvSource({"'', alternative, ny yn", "optional, [0..1], nn ny yn"})
    void choiceWithoutTheSymbolModules(String option, String group, String expected) throws Exception {
        String kconfig = "choice\n\tprompt \"Choice\"\n" + (option.isEmpty() ? "" : "\t" + option + "\n")
                + "\nconfig A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\nendchoice\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertTrue(new UVLSerializer().serialize(model).contains(group));
        assertEquals(expected, configurations(model, List.of("A", "B")));
        assertEquals(lines(kconfig), lines(new KconfigModelSerializer().serialize(strategy.transform(model))));
    }

    /** The constraint is the same for A!=y and !A, but the values are not. */
    @Test
    void roundTripStoresTheCondition() throws Exception {
        String kconfig = MODULES
                + "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A!=y\n\tselect C if A=m\n"
                + "\nconfig C\n\ttristate \"C\"\n";
        FeatureModel model = toUvl(kconfig, new KconfigModelRoundtripTransformer());
        assertEquals("A!=y", TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "B"), "dependsOn"));
        assertEquals("C if A=m", TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "B"), "select"));
        assertNull(TraVarTUtils.getAttributeValue(
                TraVarTUtils.getFeature(toUvl(kconfig, new KconfigModelOneWayTransformer()), "B"), "dependsOn"));
    }

    /** Without MODULES, the conditions with m are never met, but they are not lost. */
    @Test
    void conditionsAreKeptWithoutTheSymbolModules() throws Exception {
        String kconfig =
                "config A\n\ttristate \"A\"\n\nconfig B\n\ttristate \"B\"\n\tdepends on A=m\n\nconfig C\n\ttristate \"C\"\n\tdepends on A=y || m\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(kconfig, strategy);
        assertEquals("nnn ynn yny", configurations(model, List.of("A", "B", "C")));
        assertEquals(lines(kconfig), lines(new KconfigModelSerializer().serialize(strategy.transform(model))));
    }

    /** If the constraint was changed in the feature model, the stored condition is not used. */
    @Test
    void changedConstraintIsUsed() throws Exception {
        String kconfig =
                MODULES + "config A\n\ttristate \"A\"\n\nconfig B\n\tbool \"B\"\n\tdepends on A!=n && MODULES\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        String uvl =
                new UVLSerializer().serialize(toUvl(kconfig, strategy)).replace("B => A & MODULES", "B => A | MODULES");
        KconfigModel back = strategy.transform(new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT));
        assertTrue(new KconfigModelSerializer().serialize(back).contains("depends on A || MODULES"));
    }

    /** The way back must not change the feature model. */
    @Test
    void wayBackKeepsTheFeatureModel() throws Exception {
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        FeatureModel model = toUvl(MODULES + "config A\n\ttristate \"A\"\n\tdepends on !MODULES\n", strategy);
        String before = new UVLSerializer().serialize(model);
        assertFalse(new KconfigModelSerializer()
                .serialize(strategy.transform(model))
                .contains("A_MODULE"));
        assertEquals(before, new UVLSerializer().serialize(model));
    }
}
