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
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Symbols with the line <code>imply</code>. The rules are the ones of Linux 5.7 and later.
 */
class KconfigImplyTest {

    /** The configurations were created with kconfiglib, see {@link KconfigModuleTest}. */
    private static Stream<Arguments> files() {
        return Stream.of(
                // Only a suggestion if the user can choose the symbol
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\timply B\n\nconfig B\n\ttristate \"B\"",
                        "nnn nny nyn nyy ymm ymn ymy ynm ynn yny yym yyn yyy"),
                // Otherwise it is a default value
                Arguments.of("config A\n\ttristate \"A\"\n\timply B\n\nconfig B\n\ttristate", "nnn nyy ymm ynn yyy"),
                Arguments.of("config A\n\ttristate \"A\"\n\timply B\n\nconfig B\n\tbool", "nnn nyy ymy ynn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\timply B if MODULES\n\nconfig B\n\ttristate",
                        "nnn nyn ymm ynn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\timply B\n\nconfig B\n\ttristate\n\tdefault m",
                        "nny nyy ymm ynm yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\timply B\n\nconfig B\n\ttristate \"B\" if MODULES",
                        "nnn nyy ymm ymn ymy ynm ynn yny yym yyn yyy"),
                // In contrast to select, depends on is always met
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\timply B\n\nconfig C\n\ttristate \"C\"\n\nconfig B\n\ttristate\n\tdepends on C",
                        "nnnn nnny nynn nyyy ymmm ymmy ymnn ynnm ynnn ynny yymm yynn yyyy"),
                Arguments.of(
                        "config C\n\ttristate \"C\"\n\nconfig A\n\tbool \"A\"\n\tdepends on C\n\timply B\n\nconfig B\n\ttristate",
                        "nnnn nnny nyyy ynnm ynnn ynny yymm yyyy"),
                Arguments.of(
                        "config A\n\tbool \"A\"\n\timply C\n\tselect B\n\nconfig B\n\tbool\n\nconfig C\n\tbool\n\tdepends on !B",
                        "nnnn nyyn ynnn yyyn"),
                // Without an effect: the symbol belongs to a choice or is not defined
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\timply B\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice",
                        "nnny nnyn nyny nyyn ymny ymyn ynny ynyn yyny yyyn"),
                Arguments.of("config A\n\tbool \"A\"\n\timply FOO", "nn ny yn yy"));
    }

    @ParameterizedTest
    @MethodSource("files")
    void bothStrategiesHaveTheSameConfigurations(String file, String expected) throws Exception {
        KconfigModuleTest.assertConfigurations(expected, file);
    }

    @ParameterizedTest
    @MethodSource("files")
    void roundTripWritesTheSameFile(String file, String configurations) throws Exception {
        KconfigModuleTest.assertSameFile(file);
    }

    @Test
    void lineIsStoredForTheWayBack() throws Exception {
        FeatureModel model = KconfigModuleTest.toUvl(
                "config A\n\tbool \"A\"\n\timply B\n\timply C if !B\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n",
                new KconfigModelRoundtripTransformer());
        assertEquals("B; C if !B", TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(model, "A"), "imply"));
        assertEquals(List.of(), TraVarTUtils.getOwnConstraints(model));
    }

    @Test
    void eachDefinitionHasItsOwnCondition() throws Exception {
        KconfigModuleTest.assertConfigurations(
                "nnnn nyyn ynnn yyyy",
                "config A\n\tbool \"A\"\n\timply B\n\nif MODULES\n\nconfig A\n\tbool \"A\"\n\timply C\n\nendif\n\nconfig B\n\tbool\n\nconfig C\n\tbool");
    }
}
