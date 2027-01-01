/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 *     @author Kevin Feichtinger
 *
 * The class provides access to statistical information of the pivot model.
 *
 * Copyright 2023 Johannes Kepler University Linz
 * LIT Cyber-Physical Systems Lab
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig;

import at.jku.cps.travart.core.common.IStatistics;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.KconfigUnknownNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import java.util.function.Predicate;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.Formula;

/** Counts the symbols and the dependencies of a Kconfig model. */
public final class KconfigModelStatistics implements IStatistics<KconfigModel> {

    private static KconfigModelStatistics instance;

    private KconfigModelStatistics() {}

    /** Returns the only object of this class. */
    public static KconfigModelStatistics getInstance() {
        if (instance == null) {
            instance = new KconfigModelStatistics();
        }
        return instance;
    }

    /**
     * Counts the declared symbols, choices and menus. Symbols that are only used in a dependency, but not declared in
     * the model, are not counted.
     */
    @Override
    public int getVariabilityElementsCount(KconfigModel model) {
        return (int) count(model, node -> !(node instanceof KconfigUnknownNode));
    }

    /** Counts the "depends on" and "select" statements. */
    @Override
    public int getConstraintsCount(KconfigModel model) {
        return model.getInnerGraph().dependencies().values().stream()
                .mapToInt(KconfigModelStatistics::countStatements)
                .sum();
    }

    @Override
    public void logModelStatistics(Logger logger, KconfigModel model) {
        int selects = model.getInnerGraph().dependencies().values().stream()
                .filter(MutablePair::getRight)
                .mapToInt(KconfigModelStatistics::countStatements)
                .sum();
        logger.info("Model Name: {}", model.getName());
        logger.info("#Elements: {}", getVariabilityElementsCount(model));
        logger.info("#Boolean symbols: {}", count(model, KconfigBooleanNode.class::isInstance));
        logger.info("#Tristate symbols: {}", count(model, KconfigTristateNode.class::isInstance));
        logger.info("#Choices: {}", count(model, KconfigChoice.class::isInstance));
        logger.info("#Undeclared symbols: {}", count(model, KconfigUnknownNode.class::isInstance));
        logger.info("#Constraints: {}", getConstraintsCount(model));
        logger.info("#Depends on: {}", getConstraintsCount(model) - selects);
        logger.info("#Select: {}", selects);
    }

    /** All select statements of a node are stored in one formula. */
    private static int countStatements(MutablePair<Formula, Boolean> dependency) {
        return dependency.getRight()
                ? KconfigExpressions.writeSelects(dependency.getLeft()).size()
                : 1;
    }

    private static long count(KconfigModel model, Predicate<KconfigNode> condition) {
        return model.getNodes().stream().filter(condition).count();
    }
}
