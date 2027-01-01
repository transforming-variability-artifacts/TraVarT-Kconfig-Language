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

import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Kconfig does not need an order of the definitions, but elements must not depend on each other. */
class KconfigLoopTest {

    private static KconfigModel read(String kconfig) throws Exception {
        return new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
    }

    /** The words of all lines, sorted. The order of the definitions has no meaning. */
    private static List<String> lines(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .sorted()
                .toList();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Two menus, and a menu and a choice, whose symbols need each other
                "menu \"M\"\n\nconfig A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\tdepends on C\n\nendmenu\n\n"
                        + "menu \"N\"\n\nconfig C\n\tbool \"C\"\n\nconfig D\n\tbool \"D\"\n\tdepends on A\n\nendmenu\n",
                "menu \"M\"\n\nconfig A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\tdepends on C\n\nendmenu\n\n"
                        + "choice\n\tprompt \"CH\"\n\tdepends on A\n\nconfig C\n\tbool \"C\"\n\nconfig D\n\tbool \"D\"\n\nendchoice\n",
                // A symbol selects another one that is needed by a third one in the same menu
                "menu \"M\"\n\nconfig A\n\tbool \"A\"\n\tselect X\n\nconfig B\n\tbool \"B\"\n\nendmenu\n\n"
                        + "config X\n\tbool \"X\"\n\tdepends on B\n"
            })
    void filesWithoutARealLoopAreWritten(String kconfig) throws Exception {
        var strategy = new KconfigModelRoundtripTransformer();
        String back = new KconfigModelSerializer().serialize(strategy.transform(strategy.transform(read(kconfig))));
        assertEquals(lines(kconfig), lines(back));
        assertEquals(KconfigConfigurations.of(kconfig), KconfigConfigurations.of(back));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "config A\n\tbool \"A\"\n\tdepends on B\n\nconfig B\n\tbool \"B\"\n\tdepends on A\n",
                "config A\n\tbool \"A\"\n\tdepends on !A\n",
                "config A\n\tbool \"A\"\n\tdepends on B\n\tselect B\n\nconfig B\n\tbool \"B\"\n",
                "config A\n\tbool \"A\"\n\tdepends on B\n\nmenu \"M\"\n\tdepends on A\n\nconfig B\n\tbool \"B\"\n\nendmenu\n"
            })
    void realLoopIsAnError(String kconfig) {
        var error =
                assertThrows(IllegalStateException.class, () -> new KconfigModelSerializer().serialize(read(kconfig)));
        assertTrue(error.getMessage().startsWith("Dependency loop"), error.getMessage());
    }
}
