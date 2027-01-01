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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.common.IModelTransformer.STRATEGY;
import at.jku.cps.travart.core.common.IObservableTransformer;
import at.jku.cps.travart.core.common.ITransformationObserver;
import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.plugin.KconfigPluginImpl;
import de.vill.model.FeatureModel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The transformer of the plugin tells its observer about UVL to Kconfig. */
class KconfigObserverTest {

    private static final String UVL = """
			features
			    Root
			        mandatory
			            M
			        or
			            A
			            B
			        alternative
			            C
			            D
			        optional
			            Integer N
			""";

    private final List<String> events = new ArrayList<>();

    private final ITransformationObserver observer = new ITransformationObserver() {
        @Override
        public void elementAdded(String name) {
            events.add("added " + name);
        }

        @Override
        public void elementSplit(String name) {
            events.add("split " + name);
        }

        @Override
        public void constraintAdded(String name) {
            events.add("constraint " + name);
        }
    };

    private final IModelTransformer<KconfigModel> transformer = new KconfigPluginImpl().getTransformer();

    private void setObserver(ITransformationObserver newObserver) {
        assertInstanceOf(IObservableTransformer.class, transformer).setObserver(newObserver);
    }

    private void transform(STRATEGY strategy) throws NotSupportedVariabilityTypeException {
        FeatureModel model = new UVLDeserializer().deserialize(UVL, UVLSerializer.UVL_FORMAT);
        transformer.transform(model, "m", strategy, false);
    }

    @Test
    void observerIsToldAboutOneWay() throws NotSupportedVariabilityTypeException {
        setObserver(observer);
        transform(STRATEGY.ONE_WAY);
        assertEquals(
                List.of(
                        "added Root",
                        "added ALT_0_Root",
                        "split Root",
                        "added C",
                        "added D",
                        "added A",
                        "added B",
                        "constraint Root",
                        "added N",
                        "added M",
                        "constraint M",
                        "added NCheck",
                        "split N"),
                events);
    }

    @Test
    void roundtripAndNoObserverTellNothing() throws NotSupportedVariabilityTypeException {
        transform(STRATEGY.ONE_WAY);
        setObserver(observer);
        transform(STRATEGY.ROUNDTRIP);
        setObserver(null);
        transform(STRATEGY.ONE_WAY);
        assertEquals(List.of(), events);
    }
}
