import { build } from "esbuild";
import { createRequire } from "node:module";
import {
  lstat,
  mkdir,
  readFile,
  readdir,
  rm,
  writeFile,
} from "node:fs/promises";
import { dirname, relative, resolve, sep } from "node:path";

const root = resolve(import.meta.dirname, "..");
const dist = resolve(root, "dist");
const androidAssets = resolve(
  root,
  "..",
  "app",
  "src",
  "main",
  "assets",
  "preview",
);

const require = createRequire(import.meta.url);
const rootKatex = require("katex/package.json").version;
const pluginEntry = require.resolve("@mdit/plugin-katex");
const pluginKatexPackage = require.resolve(
  "katex/package.json",
  { paths: [dirname(pluginEntry)] },
);
const pluginKatex = require(pluginKatexPackage).version;

if (rootKatex !== pluginKatex) {
  throw new Error(
    `KaTeX JavaScript/CSS version mismatch: renderer=${pluginKatex}, `
      + `styles=${rootKatex}. Run npm install and keep the override in package.json.`,
  );
}

// Finish bundling before touching either copy of the last known working preview.
const { outputFiles } = await build({
  write: false,
  absWorkingDir: root,
  entryPoints: ["./src/index.js"],
  bundle: true,
  minify: true,
  sourcemap: false,
  outdir: dist,
  entryNames: "[name]",
  assetNames: "assets/[name]-[hash]",
  // The supported Android WebViews use WOFF2. Keep one copy of each bundled font.
  plugins: [{
    name: "katex-woff2",
    setup(builder) {
      builder.onLoad({ filter: /katex\.min\.css$/ }, async ({ path }) => {
        const source = await readFile(path, "utf8");
        const contents = source.replace(
          /,url\([^)]+\.(?:woff|ttf)\) format\("(?:woff|truetype)"\)/g, "",
        );
        if (contents.includes(".ttf)") || contents.includes(".woff)") || !contents.includes(".woff2)")) {
          throw new Error("Unexpected KaTeX font sources");
        }
        return { contents, loader: "css", resolveDir: dirname(path) };
      });
    },
  }],
  loader: { ".woff2": "file" },
});

const checkOnly = process.argv.includes("--check");
const expected = new Map(outputFiles.map((file) => [
  relative(dist, file.path).split(sep).join("/"), file.contents,
]));
expected.set("index.html", await readFile(resolve(root, "src", "index.html")));

async function listFiles(directory, prefix = "") {
  const result = [];
  let entries;
  try {
    entries = await readdir(directory, { withFileTypes: true });
  } catch (error) {
    if (error.code === "ENOENT") return result;
    throw error;
  }
  for (const item of entries) {
    if (item.isSymbolicLink()) throw new Error(`Unexpected link: ${item.name}`);
    const path = prefix + item.name;
    if (item.isDirectory()) result.push(...await listFiles(resolve(directory, item.name), path + "/"));
    else result.push(path);
  }
  return result;
}

const stale = [];
for (const directory of [dist, androidAssets]) {
  const folder = await lstat(directory).catch((error) => {
    if (error.code !== "ENOENT") throw error;
  });
  if (folder && !folder.isDirectory()) throw new Error(`Not a preview folder: ${directory}`);
  const existing = await listFiles(directory);
  for (const [name, bytes] of expected) {
    const path = resolve(directory, name);
    if (!path.startsWith(directory + sep)) throw new Error(`Unexpected asset path: ${name}`);
    if (existing.includes(name) && (await readFile(path)).equals(bytes)) continue;
    if (checkOnly) stale.push(path);
    else {
      await mkdir(dirname(path), { recursive: true });
      await writeFile(path, bytes);
    }
  }
  for (const name of existing) {
    if (expected.has(name)) continue;
    const path = resolve(directory, name);
    // Only replace obsolete KaTeX outputs. Preserve unfamiliar files for inspection.
    if (checkOnly || !/^assets\/KaTeX_[\w-]+\.(woff2?|ttf)$/.test(name)) stale.push(path);
    else await rm(path);
  }
}
if (stale.length) {
  throw new Error(`Preview resources differ. Run npm run build and inspect:\n${stale.join("\n")}`);
}
console.log(`Verified ${expected.size} preview files in both output folders.`);
