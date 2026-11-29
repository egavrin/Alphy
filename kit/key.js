// The key of the paid scripts (kit/modelcheck.js, content/pictures.js): OPENAI_API_KEY, else its line in ~/.env.
// A caller sends it only to api.openai.com and writes it nowhere.

import { readFileSync } from "node:fs";
import { join } from "node:path";

export function openAiKey() {
  if (process.env.OPENAI_API_KEY) return process.env.OPENAI_API_KEY;
  for (const line of readFileSync(join(process.env.HOME, ".env"), "utf8").split("\n")) {
    const match = /^\s*(?:export\s+)?OPENAI_API_KEY\s*=\s*(.*)$/.exec(line);
    if (match) {
      const value = match[1].trim().replace(/^(['"])(.*)\1$/, "$2");
      if (value) return value;
    }
  }
  throw new Error("no OPENAI_API_KEY");
}
