"use strict";

const fs = require("node:fs");
const path = require("node:path");

function readPrompts() {
  const xml = fs.readFileSync(
    path.join(__dirname, "../app/src/main/res/values/string_prompt.xml"),
    "utf8"
  ).replace(/\r\n/g, "\n");
  const entries = [...xml.matchAll(
    /<string\s+name="prompt_luna_classification_system"[^>]*>\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*<\/string>/g
  )];
  if (entries.length !== 1 || !entries[0][1].trim()) {
    throw new Error("Expected one Luna classification prompt in string_prompt.xml");
  }
  return { classification: entries[0][1].trim() };
}

if (require.main === module) {
  fs.writeFileSync(
    path.join(__dirname, "prompts.json"),
    JSON.stringify(readPrompts(), null, 2) + "\n"
  );
}

module.exports = { readPrompts };
