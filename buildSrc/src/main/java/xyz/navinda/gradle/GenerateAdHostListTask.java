package xyz.navinda.gradle;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

@CacheableTask
public abstract class GenerateAdHostListTask extends DefaultTask {
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?");
    private static final String REVISION = "d240e7b699c97198b7746d3d06ac4b9dc5caf2a3";

    @InputFile
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract RegularFileProperty getSourceFile();

    @OutputFile
    public abstract RegularFileProperty getOutputFile();

    @TaskAction
    public void generate() throws IOException {
        TreeSet<String> domains = new TreeSet<>();
        for (String rawLine : Files.readAllLines(getSourceFile().get().getAsFile().toPath())) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue;
            String[] fields = line.split("\\s+");
            if (fields.length != 2 ||
                !(fields[0].equals("0.0.0.0") || fields[0].equals("127.0.0.1"))) {
                continue;
            }
            String domain = fields[1].toLowerCase(java.util.Locale.ROOT);
            if (validDomain(domain)) domains.add(domain);
        }
        if (domains.size() < 1_000 || domains.size() > 3_000) {
            throw new GradleException("ad_host_list_count_out_of_range:" + domains.size());
        }
        StringBuilder output = new StringBuilder()
            .append("# WhatZitTooya Ad-Block HOSTS, MIT license\n")
            .append("# Upstream revision ").append(REVISION).append('\n');
        domains.forEach(domain -> output.append(domain).append('\n'));
        var outputPath = getOutputFile().get().getAsFile().toPath();
        Files.createDirectories(outputPath.getParent());
        Files.writeString(outputPath, output.toString(), StandardCharsets.UTF_8);
    }

    private static boolean validDomain(String domain) {
        if (domain.length() > 253) return false;
        for (String label : domain.split("\\.", -1)) {
            if (label.length() > 63 || !LABEL.matcher(label).matches()) return false;
        }
        return true;
    }
}
