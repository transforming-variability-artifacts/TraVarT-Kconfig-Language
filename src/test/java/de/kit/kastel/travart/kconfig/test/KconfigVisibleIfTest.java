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
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group.GroupType;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Menus with the line <code>visible if</code>.
 */
class KconfigVisibleIfTest {

    /** The configurations were created with kconfiglib, see {@link KconfigModuleTest}. */
    private static Stream<Arguments> files() {
        return Stream.of(
                // Not visible symbols can only have their default value
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nconfig B\n\tbool \"B\"\n\nendmenu",
                        "nnn nyn nyy ymn ymy ynn yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nconfig B\n\tbool \"B\"\n\tdefault y\n\nendmenu",
                        "nny nyn nyy ymn ymy yny yyn yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if !A\n\nconfig B\n\ttristate \"B\"\n\tdefault m\n\nendmenu",
                        "nnn nny nyy ymm ymn ynm ynn yny yym"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A=y\n\tvisible if MODULES\n\nconfig B\n\ttristate \"B\"\n\nendmenu",
                        "nnn nyn ymn ynn yym yyn yyy"),
                // The own condition of the prompt is needed too
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nconfig B\n\tbool \"B\" if MODULES\n\tdefault y\n\nendmenu",
                        "nny nyy ymn ymy yny yyn yyy"),
                // It also applies to menus in the menu, but not to symbols without a prompt
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nmenu \"Inner\"\n\tvisible if MODULES\n\nconfig B\n\tbool \"B\"\n\nendmenu\n\nconfig C\n\tbool\n\tdefault y\n\nendmenu",
                        "nnny nyny ymny ymyy ynny yyny yyyy"),
                // A choice is not there
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nchoice\n\tprompt \"Choice\"\n\nconfig B\n\tbool \"B\"\n\nconfig C\n\tbool \"C\"\n\nendchoice\n\nendmenu",
                        "nnnn nyny nyyn ymny ymyn ynnn yyny yyyn"),
                // In contrast to depends on, it can be selected
                Arguments.of(
                        "config A\n\tbool \"A\"\n\tselect B\n\nmenu \"Menu\"\n\tvisible if !A\n\nconfig B\n\tbool \"B\"\n\nendmenu",
                        "nnn nny nyy ynn yny yyy"),
                Arguments.of(
                        "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\tdepends on MODULES\n\nconfig B\n\tbool \"B\"\n\nendmenu",
                        "nnn nyn ymn ymy ynn yyn yyy"));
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

    /** The menu itself is always there, and the condition is stored for the way back. */
    @Test
    void conditionIsStoredAtTheMenu() throws Exception {
        FeatureModel model = KconfigModuleTest.toUvl(
                "config A\n\tbool \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nconfig B\n\tbool \"B\"\n\nendmenu\n",
                new KconfigModelRoundtripTransformer());
        Feature menu = TraVarTUtils.getFeature(model, "Menu");
        assertEquals("A", TraVarTUtils.getAttributeValue(menu, "visibleIf"));
        assertEquals(GroupType.MANDATORY, menu.getParentGroup().GROUPTYPE);
        assertEquals(
                List.of("!A => !B"),
                TraVarTUtils.getOwnConstraints(model).stream()
                        .map(c -> c.toString().replaceAll("[()]", ""))
                        .toList());
    }

    /** Only the first definition is in the menu, the other one has its own condition. */
    @Test
    void symbolWithTwoDefinitions() throws Exception {
        KconfigModuleTest.assertConfigurations(
                "nny nyn nyy ymn ymy ynn yny yyn yyy",
                "config A\n\ttristate \"A\"\n\nmenu \"Menu\"\n\tvisible if A\n\nconfig B\n\tbool \"B\"\n\tdefault y\n\nendmenu\n\nconfig B\n\tbool \"B\" if MODULES");
    }
}
