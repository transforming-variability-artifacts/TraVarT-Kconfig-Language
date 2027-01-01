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

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The title of a Kconfig file, for example <code>mainmenu "Router"</code>.
 */
class KconfigMainMenuTest {

    private static final String SYMBOL = "config A\n\tbool \"A\"\n";

    private static List<IModelTransformer<KconfigModel>> strategies() {
        return List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer());
    }

    private static String roundTrip(String file) throws Exception {
        IModelTransformer<KconfigModel> strategy = new KconfigModelRoundtripTransformer();
        return new KconfigModelSerializer().serialize(strategy.transform(KconfigModuleTest.toUvl(file, strategy)));
    }

    private static Object titleInUvl(String file, IModelTransformer<KconfigModel> strategy) throws Exception {
        return TraVarTUtils.getAttributeValue(
                KconfigModuleTest.toUvl(file, strategy).getRootFeature(), "mainmenu");
    }

    @ParameterizedTest
    @MethodSource("strategies")
    void titleIsAnAttributeOfTheRoot(IModelTransformer<KconfigModel> strategy) throws Exception {
        assertEquals("Router", titleInUvl("mainmenu \"Router\"\n\n" + SYMBOL, strategy));
        assertNull(titleInUvl(SYMBOL, strategy));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"Router", "Linux Kernel v2.6.11", "Linux/$ARCH $KERNELVERSION", "The \\\"new\\\" C:\\\\ one"})
    void titleIsTheFirstLineOfTheFileAgain(String title) throws Exception {
        String line = "mainmenu \"" + title + "\"";
        assertEquals(line, roundTrip(line + "\n\n" + SYMBOL).lines().findFirst().orElseThrow());
    }

    @Test
    void noTitleIsAdded() throws Exception {
        assertFalse(roundTrip(SYMBOL).contains("mainmenu"));
    }

    @Test
    void textOfAMenuCanContainQuotes() throws Exception {
        KconfigModuleTest.assertSameFile("menu \"The \\\"new\\\" one\"\n\n" + SYMBOL + "\nendmenu");
    }

    /** As in Kconfig. */
    @Test
    void lastTitleIsUsed() throws Exception {
        assertEquals(
                "Two",
                titleInUvl(
                        "mainmenu \"One\"\n" + SYMBOL + "\nmainmenu \"Two\"\n",
                        new KconfigModelRoundtripTransformer()));
    }

    /** Without quotes, the title could be mistaken for a symbol. */
    @Test
    void titleDoesNotChangeOtherNames() throws Exception {
        FeatureModel model = KconfigModuleTest.toUvl(
                "mainmenu Router\n\nmenu \"Router\"\n\n" + SYMBOL + "\nendmenu\n",
                new KconfigModelRoundtripTransformer());
        assertNotNull(TraVarTUtils.getFeature(model, "Router"));
    }
}
