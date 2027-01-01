/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kaan Berk Yaman
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.io;

import at.jku.cps.travart.core.common.Format;
import at.jku.cps.travart.core.common.IDeserializer;
import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import de.kit.kastel.travart.kconfig.factory.impl.KconfigModelFactory;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigModelImpl;
import de.kit.kastel.travart.kconfig.parser.KconfigParserDispatcher;
import de.kit.kastel.travart.kconfig.parser.TreeProcessor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.antlr.runtime.tree.CommonTree;

/** Reads Kconfig files. */
public class KconfigModelDeserializer implements IDeserializer<KconfigModel> {

    /** For example <code>car.Kconfig</code>, <code>Kconfig</code>, <code>Kconfig.debug</code> or <code>Config.in</code>. */
    private static final Pattern FILE_NAME = Pattern.compile("(.*\\.)?Kconfig(\\..*)?|Config\\.in(\\..*)?");

    private final KconfigModelFactory factory;

    public KconfigModelDeserializer() {
        factory = KconfigModelFactory.getInstance();
    }

    @Override
    public Iterable<String> fileExtensions() {
        return Collections.unmodifiableList(List.of(KconfigFormat.FILE_EXTENSION));
    }

    @Override
    public KconfigModel deserialize(String serial, Format format) throws NotSupportedVariabilityTypeException {
        try {
            KconfigParserDispatcher parser = new KconfigParserDispatcher();
            return createModel(parser.parse(serial), parser);
        } catch (IOException e) {
            throw new NotSupportedVariabilityTypeException(e);
        }
    }

    private KconfigModel createModel(CommonTree tree, KconfigParserDispatcher parser) {
        KconfigModelImpl km = factory.create();
        // Process syntax tree to KconfigGraph
        TreeProcessor tp = new TreeProcessor(parser.getMetadata());
        tp.processAST(tree, null, false);
        // Insert graph into wrapper object
        km.addAll(tp.getGraph());
        km.setMainMenu(tp.getMainMenu());
        return km;
    }

    /** Also reads all files that are included with <code>source</code>. */
    // TODO Find across-the-board for correctly setting modelName/modelPath etc.
    @Override
    public KconfigModel deserializeFromFile(Path filePath) throws IOException, NotSupportedVariabilityTypeException {
        if (!FILE_NAME.matcher(filePath.getFileName().toString()).matches()) {
            throw new NotSupportedVariabilityTypeException(
                    "No supported text format found that matches the given file's extension.");
        }
        if (!Files.exists(filePath)) {
            throw new NoSuchFileException(filePath.toString());
        }
        try {
            KconfigParserDispatcher parser = new KconfigParserDispatcher();
            KconfigModel model = createModel(parser.parse(filePath), parser);
            model.setSourceFile(filePath.toString());
            return model;
        } catch (IOException e) {
            throw new NotSupportedVariabilityTypeException(e);
        }
    }

    @Override
    public Iterable<Format> supportedFormats() {
        return List.of(KconfigFormat.getInstance());
    }
}
