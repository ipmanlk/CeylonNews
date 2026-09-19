#!/usr/bin/env node
// Generates Android vector drawables from the Phosphor icon set.
//
// Every icon the app draws is a checked-in XML file, so the build never reaches
// the network and the artwork is reviewable. Run `npm install` then
// `npm run gen-icons` from this directory after changing the inventory below.
//
// Phosphor ships each weight as its own pre-outlined SVG, so a regular icon is
// `<name>.svg` and a fill icon is `<name>-fill.svg`. The SVGs use a 256 x 256
// view box and a single filled path, which maps directly onto a VectorDrawable.

import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const toolDir = dirname(fileURLToPath(import.meta.url));
const assetsDir = join(toolDir, "node_modules", "@phosphor-icons", "core", "assets");
const outDir = join(toolDir, "..", "core", "designsystem", "src", "main", "res", "drawable");

// The icons the screens draw, and the weights each one needs.
const inventory = [
    { name: "arrow-left", weights: ["regular"] },
    { name: "arrow-square-out", weights: ["regular"] },
    { name: "bookmark", weights: ["fill"] },
    { name: "bookmark-simple", weights: ["regular", "fill"] },
    { name: "broom", weights: ["fill"] },
    { name: "calendar-blank", weights: ["regular"] },
    { name: "caret-right", weights: ["regular"] },
    { name: "clock-counter-clockwise", weights: ["regular", "fill"] },
    { name: "envelope", weights: ["regular"] },
    { name: "gear", weights: ["regular", "fill"] },
    { name: "hard-drive", weights: ["fill"] },
    { name: "house", weights: ["regular", "fill"] },
    { name: "magnifying-glass", weights: ["regular", "fill"] },
    { name: "moon", weights: ["fill"] },
    { name: "newspaper", weights: ["fill"] },
    { name: "newspaper-clipping", weights: ["fill"] },
    { name: "text-aa", weights: ["regular", "fill"] },
    { name: "text-t", weights: ["fill"] },
    { name: "translate", weights: ["fill"] },
    { name: "trash", weights: ["regular"] },
    { name: "warning-circle", weights: ["regular"] },
    { name: "wifi-slash", weights: ["regular"] },
    { name: "x", weights: ["regular"] },
    { name: "x-circle", weights: ["regular"] },
    { name: "arrow-up", weights: ["regular"] },
    { name: "share-network", weights: ["regular"] },
];

function sourceFile(name, weight) {
    return join(assetsDir, weight, weight === "fill" ? `${name}-fill.svg` : `${name}.svg`);
}

function drawableName(name, weight) {
    return `ic_ph_${name.replace(/-/g, "_")}_${weight}`;
}

// Reads the view box and the filled paths out of one Phosphor SVG.
function parseSvg(name, svg) {
    const viewBox = svg.match(/viewBox="([^"]+)"/);
    if (viewBox === null) {
        throw new Error(`${name}: no viewBox`);
    }
    const [width, height] = viewBox[1].trim().split(/\s+/).slice(2);
    const paths = [...svg.matchAll(/<path\b([^>]*)\/?>/g)].map((match) => match[1]);
    if (paths.length === 0) {
        throw new Error(`${name}: no path elements`);
    }
    const shapes = paths.map((attributes) => {
        const d = attributes.match(/\bd="([^"]+)"/);
        if (d === null) {
            throw new Error(`${name}: path without a d attribute`);
        }
        const fillRule = attributes.match(/fill-rule="([^"]+)"/);
        const fillType =
            fillRule !== null ? `\n        android:fillType="${fillRule[1] === "evenodd" ? "evenOdd" : "nonZero"}"` : "";
        return `    <path\n        android:fillColor="#FF000000"${fillType}\n        android:pathData="${d[1].replace(/\s+/g, " ").trim()}" />`;
    });
    return { width, height, shapes };
}

function vectorXml(name, weight, svg) {
    const { width, height, shapes } = parseSvg(name, svg);
    return [
        `<?xml version="1.0" encoding="utf-8"?>`,
        `<!-- Phosphor ${name} (${weight}). Generated from @phosphor-icons/core. -->`,
        `<vector xmlns:android="http://schemas.android.com/apk/res/android"`,
        `    android:width="24dp"`,
        `    android:height="24dp"`,
        `    android:viewportWidth="${width}"`,
        `    android:viewportHeight="${height}">`,
        ...shapes,
        `</vector>`,
        ``,
    ].join("\n");
}

mkdirSync(outDir, { recursive: true });
let written = 0;
for (const icon of inventory) {
    for (const weight of icon.weights) {
        const svg = readFileSync(sourceFile(icon.name, weight), "utf8");
        const xml = vectorXml(icon.name, weight, svg);
        writeFileSync(join(outDir, `${drawableName(icon.name, weight)}.xml`), xml);
        written += 1;
    }
}
console.log(`Wrote ${written} drawables to ${outDir}`);
