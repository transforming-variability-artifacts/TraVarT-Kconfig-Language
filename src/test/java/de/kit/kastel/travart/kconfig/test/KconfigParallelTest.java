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

import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Several transformations at the same time must not change each other, for
 * example in a web application.
 */
class KconfigParallelTest {

    private static final int NUMBER_OF_MODELS = 2000;

    /** The names are the same in all models, only the groups differ. */
    private static String model(int number) {
        return """
				features
				    Root
				        %s
				            A
				            B
				        optional
				            C
				constraints
				    C => A
				""".formatted(number % 2 == 0 ? "or" : "optional");
    }

    private static String toKconfig(int number) {
        try {
            return new KconfigModelSerializer()
                    .serialize(new KconfigModelOneWayTransformer()
                            .transform(new UVLDeserializer().deserialize(model(number), UVLSerializer.UVL_FORMAT)));
        } catch (NotSupportedVariabilityTypeException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void parallelTransformationsGiveTheSameResults() {
        List<String> expected = List.of(toKconfig(0), toKconfig(1));
        List<String> results = IntStream.range(0, NUMBER_OF_MODELS)
                .parallel()
                .mapToObj(KconfigParallelTest::toKconfig)
                .toList();
        for (int i = 0; i < NUMBER_OF_MODELS; i++) {
            assertEquals(expected.get(i % 2), results.get(i));
        }
    }
}
