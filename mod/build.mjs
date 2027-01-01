// Buduje mod Zorzy bez Gradle: od wersji 26 Minecraft nie jest zaciemniony, więc wystarczy javac
// i pliki gry, które launcher już pobrał (profil 26.4.1 z Fabric, uruchomiony choć raz, z Fabric API).
// Użycie: node mod/build.mjs            (ZORZA_DATA_DIR wskazuje inny folder danych, JAVA_HOME inną Javę 25)
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const MC = "26.4.1";
const here = import.meta.dirname;
const data = process.env.ZORZA_DATA_DIR || path.join(process.env.APPDATA || os.homedir(), ".zorza");
const exe = process.platform === "win32" ? ".exe" : "";
const all = (dir, end) => fs.existsSync(dir) ? fs.readdirSync(dir, { recursive: true }).filter((f) => f.endsWith(end)).map((f) => path.join(dir, f)) : [];
const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin") : path.dirname(all(path.join(data, "runtimes", "java-runtime-epsilon"), "javac" + exe)[0]);
const run = (tool, args, cwd) => execFileSync(path.join(java, tool + exe), args, { stdio: "inherit", cwd });

const out = path.join(here, "build");
fs.rmSync(out, { recursive: true, force: true });
fs.mkdirSync(out);
const api = all(data, ".jar").find((f) => /^fabric-api-\d.*26\.4/.test(path.basename(f)));
if (!api) throw new Error("Brak Fabric API dla " + MC + " w " + data);
fs.mkdirSync(path.join(out, "api"));
run("jar", ["xf", api], path.join(out, "api"));
const libs = [path.join(data, "versions", MC, MC + ".jar"), ...all(path.join(data, "libraries"), ".jar"), ...all(path.join(out, "api", "META-INF", "jars"), ".jar")];
// MixinExtras jest schowane wewnątrz loadera Fabric
const loader = libs.filter((f) => path.basename(f).startsWith("fabric-loader-")).sort().at(-1);
fs.mkdirSync(path.join(out, "loader"));
run("jar", ["xf", loader, "META-INF/jars"], path.join(out, "loader"));
libs.push(...all(path.join(out, "loader"), ".jar"));

function build(src, res, target, extra = []) {
  const classes = path.join(out, path.basename(target, ".jar"));
  fs.writeFileSync(path.join(out, "args.txt"), ["-proc:none", "-Xlint:all,-classfile,-processing,-path", "-encoding", "UTF-8", "--release", "25", "-d", classes, "-cp", [...libs, ...extra].join(path.delimiter), ...all(src, ".java")].map((a) => `"${a.replaceAll("\\", "/")}"`).join("\n"));
  run("javac", ["@" + path.join(out, "args.txt")]);
  // stała data, żeby ten sam kod dawał ten sam plik
  run("jar", ["--create", "--file", target, "--date", "2027-01-01T00:00:00Z", "-C", classes, ".", "-C", res, "."]);
  console.log(target, fs.statSync(target).size);
  return classes;
}
const classes = build(path.join(here, "src"), path.join(here, "res"), path.join(here, "..", "app", "src-tauri", "assets", "zorza-mod.jar"));
if (process.argv[2] === "test") build(path.join(here, "test"), path.join(here, "test-res"), path.join(out, "zorza-test.jar"), [classes]);
