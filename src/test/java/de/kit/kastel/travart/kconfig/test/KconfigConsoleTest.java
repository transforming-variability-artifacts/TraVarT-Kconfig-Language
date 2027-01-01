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

import at.jku.cps.travart.core.common.IModelTransformer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigModelImpl;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Messages belong into the log, where the user can switch them off. A condition
 * that cannot be transformed is an error, so that it is never lost.
 */
class KconfigConsoleTest {

    private static final String FILE = """
			config A
				bool "A"
				select C

			config B
				tristate "B"
				depends on A

			config C
				bool "C"

			menu "Menu"
				depends on B

			config D
				bool "D"
				depends on A && !C
				depends on FOO

			endmenu
			""";

    private static List<IModelTransformer<KconfigModel>> strategies() {
        return List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer());
    }

    @Test
    void nothingIsWrittenToTheConsole() throws Exception {
        // The logger looks for the console only once, so it has to be there before
        transformAll();
        PrintStream out = System.out;
        PrintStream err = System.err;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        try (PrintStream stream = new PrintStream(console)) {
            System.setOut(stream);
            System.setErr(stream);
            transformAll();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        assertEquals("", console.toString());
    }

    private static void transformAll() throws Exception {
        for (IModelTransformer<KconfigModel> strategy : strategies()) {
            new KconfigModelSerializer().serialize(strategy.transform(KconfigModuleTest.toUvl(FILE, strategy)));
        }
    }

    private static Stream<Boolean> missingSymbols() {
        return Stream.of(true, false);
    }

    /** This is only possible for a model that was not read from a file. */
    @ParameterizedTest
    @MethodSource("missingSymbols")
    void conditionWithAMissingSymbolIsAnError(boolean isSourceMissing) {
        KconfigBooleanNode a = new KconfigBooleanNode("A", null);
        KconfigBooleanNode b = new KconfigBooleanNode("B", null);
        KconfigModelImpl model = new KconfigModelImpl("test");
        model.add(isSourceMissing ? b : a);
        model.addDependency(a, b, false);
        Exception error = assertThrows(
                IllegalStateException.class, () -> new KconfigModelRoundtripTransformer().transform(model));
        assertTrue(error.getMessage().contains("of A cannot be transformed"), error.getMessage());
    }
}
