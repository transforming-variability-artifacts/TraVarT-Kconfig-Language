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

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Comparisons with a number that the user does not see and that has no default.
 * Kconfig still uses the nearest limit of its <code>range</code>, but not if
 * <code>0</code> is inside of it.
 */
class KconfigEmptyNumberTest {

    private static String kconfig(String optionsOfN, String comparison) {
        return "config A\n\tbool \"A\"\n\nconfig N\n" + optionsOfN + "\nconfig B\n\tbool \"B\"\n\tdepends on "
                + comparison + "\n";
    }

    /** Returns the constraint of B, with both strategies. */
    private static String constraint(String kconfig) throws Exception {
        List<String> results = List.of(
                toConstraint(kconfig, new KconfigModelOneWayTransformer()),
                toConstraint(kconfig, new KconfigModelRoundtripTransformer()));
        assertEquals(results.getFirst(), results.getLast());
        return results.getFirst();
    }

    private static String toConstraint(String kconfig, IModelTransformer<KconfigModel> strategy) throws Exception {
        return TraVarTUtils.getOwnConstraints(KconfigModuleTest.toUvl(kconfig, strategy)).stream()
                .map(c -> c.toString().replaceAll("!\\((\\w+)\\)", "!$1"))
                .filter(c -> c.startsWith("B => "))
                .findFirst()
                .orElseThrow();
    }

    @ParameterizedTest
    @CsvSource({
        // An empty number comes before all others, but 5 does not
        "N<3, B => (!N | N < 3) & !(!N & !A)", "N<=5, B => !N | N <= 5", "N<=4, B => (!N | N <= 4) & !(!N & !A)",
        "N>4, B => N & N > 4 | !N & !A", "N>5, B => N & N > 5", "N>=5, B => N & N >= 5 | !N & !A",
        "N=5, B => N & N == 5 | !N & !A", "N=0, B => N & N == 0"
    })
    void lowerLimitIsCompared(String comparison, String expected) throws Exception {
        String kconfig = kconfig("\tint \"N\" if A\n\trange 5 9\n", comparison);
        assertEquals(expected, constraint(kconfig));
        KconfigModuleTest.assertSameFile(kconfig);
    }

    /** 0 is in the range, or the number always has a value when its range applies. */
    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {"\"N\" if A; range 0 9", "\"N\" if A; range 5 9 if A", "\"N\"; range 5 9", "; default 7"})
    void rangeWithoutAnEffect(String prompt, String option) throws Exception {
        String kconfig = kconfig("\tint" + (prompt == null ? "" : " " + prompt) + "\n\t" + option + "\n", "N<3");
        assertEquals("B => !N | N < 3", constraint(kconfig));
        KconfigModuleTest.assertSameFile(kconfig);
    }

    @Test
    void theFirstRangeApplies() throws Exception {
        String kconfig = kconfig("\tint \"N\" if A\n\trange 1 9 if A\n\trange 2 9\n", "N=2");
        assertEquals("B => N & N == 2 | !N & !A", constraint(kconfig));
    }

    @Test
    void twoNumbers() throws Exception {
        String kconfig = kconfig("\tint \"N\" if A\n\trange 5 9\n\nconfig M\n\tint \"M\"\n", "N<M");
        assertEquals("B => (!N & M | N & M & N < M) & !(!N & !A) | !N & !A & (M & M > 5)", constraint(kconfig));
        KconfigModuleTest.assertSameFile(kconfig);
    }
}
