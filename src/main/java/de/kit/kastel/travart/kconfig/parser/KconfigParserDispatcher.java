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
package de.kit.kastel.travart.kconfig.parser;

import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.antlr.runtime.ANTLRStringStream;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.RecognitionException;
import org.antlr.runtime.tree.CommonTree;
import org.antlr.runtime.tree.Tree;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Invoke ANTLR-generated parser on a Kconfig file.
 */
public class KconfigParserDispatcher {

    private static final Logger LOGGER = LogManager.getLogger();

    private final Map<Tree, List<KconfigMetadata>> metadata = new IdentityHashMap<>();

    /** Reads a file and all files that it includes with <code>source</code>. */
    public CommonTree parse(Path file) throws IOException {
        Map<Integer, List<String>> comments = new HashMap<>();
        String text = KconfigPreprocessor.prepare(KconfigIncludes.readText(file), comments);
        return addMetadata(parse(text, new KconfigIncludes(file, text)), comments);
    }

    /**
     * Returns the metadata of the symbols and choices in the syntax tree. Included
     * files are left out, because TraVarT writes everything into one file.
     */
    public Map<Tree, List<KconfigMetadata>> getMetadata() {
        return metadata;
    }

    private CommonTree addMetadata(CommonTree tree, Map<Integer, List<String>> comments) {
        if (!comments.isEmpty()) {
            findElements(tree, comments);
            comments.values()
                    .forEach(texts ->
                            LOGGER.warn("The metadata {} is ignored, it is not above a symbol or choice", texts));
        }
        return tree;
    }

    private void findElements(CommonTree tree, Map<Integer, List<String>> comments) {
        boolean isElement = tree.getType() == LKCParser.CONFIG || tree.getType() == LKCParser.CHOICE;
        // Only the main file has no name
        if (isElement
                && tree.getToken().getInputStream().getSourceName() == null
                && comments.containsKey(tree.getLine())) {
            List<KconfigMetadata> valid = new ArrayList<>();
            for (String text : comments.remove(tree.getLine())) {
                KconfigMetadata.parse(text)
                        .ifPresentOrElse(
                                valid::add,
                                () -> LOGGER.warn(
                                        "The metadata {} in line {} is not valid, it is ignored",
                                        text,
                                        tree.getLine()));
            }
            metadata.put(tree, valid);
        }
        for (int i = 0; i < tree.getChildCount(); i++) {
            findElements((CommonTree) tree.getChild(i), comments);
        }
    }

    /** Reads a text. Included files are left out, because their folder is not known. */
    public CommonTree parse(String parsed) throws IOException {
        Map<Integer, List<String>> comments = new HashMap<>();
        String text = KconfigPreprocessor.prepare(parsed, comments);
        return addMetadata(parse(text, new KconfigIncludes(null, text)), comments);
    }

    private static CommonTree parse(String text, KconfigIncludes includes) throws IOException {
        try {
            CommonTree tree = parse(text, null, includes);
            // A file without any statement
            return tree == null ? new CommonTree() : tree;
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    /**
     * Without the check, ANTLR skips invalid parts of the file and the resulting
     * model would silently differ from the file.
     *
     * @param name is a part of the error messages, or null for the main file
     */
    static CommonTree parse(String text, String name, KconfigIncludes includes) throws IOException {
        ANTLRStringStream stream = new ANTLRStringStream(text);
        stream.name = name;
        LKCLexer lexer = new LKCLexer(stream);
        LKCParser parser = new LKCParser(new CommonTokenStream(lexer));
        parser.setIncludes(includes);
        CommonTree tree;
        try {
            tree = parser.input().getTree();
        } catch (RecognitionException e) {
            throw new IOException(e);
        }
        List<String> errors = new ArrayList<>(lexer.getErrors());
        errors.addAll(parser.getErrors());
        if (!errors.isEmpty()) {
            throw new IOException("Invalid Kconfig: " + String.join("; ", errors));
        }
        return tree;
    }
}
