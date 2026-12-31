//! Odczyt danych moda z pliku .jar i sprawdzanie, czy mody w profilu maja wszystko, czego potrzebuja.

use serde::Serialize;
use serde_json::Value;
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::io::{Cursor, Read, Seek};
use std::path::Path;

#[derive(Default, Debug, Clone)]
pub struct JarInfo {
    /// Identyfikatory modow z samego pliku.
    pub ids: Vec<String>,
    /// To samo razem z bibliotekami spakowanymi w srodku.
    pub provides: HashSet<String>,
    /// Wymagane mody (bez opcjonalnych i serwerowych).
    pub needs: Vec<String>,
    /// Dozwolone wersje wymaganych modow (tylko Fabric): wystarczy jeden pasujacy warunek z listy.
    pub ranges: HashMap<String, Vec<String>>,
    pub versions: HashMap<String, String>,
    /// Loadery, dla ktorych plik ma opis. Puste = nie wiadomo.
    pub loaders: Vec<&'static str>,
}

#[derive(Serialize, Debug, Clone, PartialEq)]
pub struct Problem {
    /// "missing" | "disabled" | "duplicate" | "broken" | "loader" | "version"
    pub kind: &'static str,
    pub title: String,
    pub file: String,
    /// Czego brakuje albo z czym sie powtarza.
    pub what: String,
}

fn read_entry<R: Read + Seek>(zip: &mut zip::ZipArchive<R>, name: &str) -> Option<Vec<u8>> {
    let mut buf = Vec::new();
    zip.by_name(name).ok()?.take(64 << 20).read_to_end(&mut buf).ok()?;
    Some(buf)
}

/// Niektore mody maja w JSON-ie gole znaki nowej linii w tekstach, wiec zamieniamy je na spacje.
fn json(raw: &[u8]) -> Option<Value> {
    let text: String = String::from_utf8_lossy(raw).trim_start_matches('\u{feff}').chars().map(|c| if c.is_control() { ' ' } else { c }).collect();
    serde_json::from_str(&text).ok()
}

fn list(v: &Value) -> &[Value] {
    v.as_array().map(Vec::as_slice).unwrap_or_default()
}

fn text(v: &Value) -> Option<String> {
    v.as_str().filter(|x| !x.is_empty()).map(str::to_string)
}

fn fabric(v: &Value, out: &mut JarInfo, nested: &mut Vec<String>) {
    if let (Some(id), Some(ver)) = (text(&v["id"]), text(&v["version"])) {
        out.versions.insert(id, ver);
    }
    for (id, want) in v["depends"].as_object().into_iter().flatten() {
        let any = if want.is_array() { list(want).iter().filter_map(text).collect() } else { text(want).into_iter().collect() };
        out.ranges.insert(id.clone(), any);
    }
    out.ids.extend(text(&v["id"]));
    out.provides.extend(list(&v["provides"]).iter().filter_map(text));
    if v["environment"] != "server" {
        out.needs.extend(v["depends"].as_object().into_iter().flatten().map(|(k, _)| k.clone()));
    }
    nested.extend(list(&v["jars"]).iter().filter_map(|j| text(&j["file"])));
}

fn quilt(v: &Value, out: &mut JarInfo, nested: &mut Vec<String>) {
    let q = &v["quilt_loader"];
    out.ids.extend(text(&q["id"]));
    let id_of = |x: &Value| text(x).or_else(|| text(&x["id"])).map(|i| i.rsplit(':').next().unwrap_or_default().to_string());
    out.provides.extend(list(&q["provides"]).iter().filter_map(id_of));
    // zagniezdzona lista oznacza "jeden z", wiec jej nie wymagamy
    out.needs.extend(list(&q["depends"]).iter().filter(|d| d["optional"] != true).filter_map(id_of));
    nested.extend(list(&q["jars"]).iter().filter_map(text));
}

fn forge(raw: &[u8], out: &mut JarInfo) {
    let Ok(v) = toml::from_str::<Value>(&String::from_utf8_lossy(raw)) else { return };
    let ids: Vec<String> = list(&v["mods"]).iter().filter_map(|m| text(&m["modId"])).collect();
    for id in &ids {
        for d in list(&v["dependencies"][id]) {
            let required = match d["type"].as_str() {
                Some(t) => t.eq_ignore_ascii_case("required"),
                None => d["mandatory"].as_bool().unwrap_or(false),
            };
            if required && !d["side"].as_str().is_some_and(|x| x.eq_ignore_ascii_case("server")) {
                out.needs.extend(text(&d["modId"]));
            }
        }
    }
    out.ids.extend(ids);
}

/// `loader` wybiera opis, gdy plik obsluguje kilka loaderow naraz.
fn read<R: Read + Seek>(reader: R, loader: &str, depth: u8) -> Option<JarInfo> {
    let mut zip = zip::ZipArchive::new(reader).ok()?;
    let mut out = JarInfo::default();
    let mut nested = Vec::new();
    let metas = [
        ("fabric", "fabric.mod.json"),
        ("quilt", "quilt.mod.json"),
        ("forge", "META-INF/mods.toml"),
        ("neoforge", "META-INF/neoforge.mods.toml"),
    ];
    let present: Vec<(&'static str, &str)> = metas.into_iter().filter(|(_, f)| zip.index_for_name(f).is_some()).collect();
    out.loaders = present.iter().map(|(l, _)| *l).collect();
    let order: &[&str] = match loader {
        "quilt" => &["quilt", "fabric"],
        "neoforge" => &["neoforge", "forge"],
        "forge" => &["forge"],
        _ => &["fabric"],
    };
    let chosen = order.iter().find_map(|l| present.iter().find(|(p, _)| p == l)).or(present.first());
    if let Some((kind, file)) = chosen {
        let raw = read_entry(&mut zip, file)?;
        match *kind {
            "fabric" => fabric(&json(&raw).unwrap_or_default(), &mut out, &mut nested),
            "quilt" => quilt(&json(&raw).unwrap_or_default(), &mut out, &mut nested),
            _ => forge(&raw, &mut out),
        }
    }
    if let Some(v) = read_entry(&mut zip, "META-INF/jarjar/metadata.json").and_then(|r| json(&r)) {
        nested.extend(list(&v["jars"]).iter().filter_map(|j| text(&j["path"])));
    }
    out.provides.extend(out.ids.iter().cloned());
    if depth < 4 {
        for name in nested {
            if let Some(inner) = read_entry(&mut zip, &name).and_then(|raw| read(Cursor::new(raw), loader, depth + 1)) {
                out.provides.extend(inner.provides);
                for (id, v) in inner.versions {
                    out.versions.entry(id).or_insert(v);
                }
            }
        }
    }
    Some(out)
}

/// None = pliku nie da sie otworzyc jako .jar.
pub fn info(path: &Path, loader: &str) -> Option<JarInfo> {
    read(std::io::BufReader::new(std::fs::File::open(path).ok()?), loader, 0)
}

/// Wersja jako liczby i ewentualny dopisek po "-" (np. beta). None = zapis, ktorego nie umiemy porownac.
fn parse(v: &str) -> Option<(Vec<u64>, Option<String>)> {
    let v = v.split('+').next()?;
    let (nums, pre) = v.split_once('-').map_or((v, None), |(a, b)| (a, Some(b.to_string())));
    Some((nums.split('.').map(|n| n.parse().ok()).collect::<Option<_>>()?, pre))
}

fn compare(a: &(Vec<u64>, Option<String>), b: &(Vec<u64>, Option<String>)) -> Ordering {
    let at = |v: &[u64], i: usize| v.get(i).copied().unwrap_or(0);
    let nums = (0..a.0.len().max(b.0.len())).map(|i| at(&a.0, i).cmp(&at(&b.0, i))).find(|o| o.is_ne());
    nums.unwrap_or_else(|| match (&a.1, &b.1) {
        (None, None) => Ordering::Equal,
        (None, _) => Ordering::Greater,
        (_, None) => Ordering::Less,
        (Some(x), Some(y)) => {
            let part = |t: &str| t.split('.').map(|p| p.parse::<u64>().map_or((1, 0, p.to_string()), |n| (0, n, String::new()))).collect::<Vec<_>>();
            if x.is_empty() || y.is_empty() { x.len().cmp(&y.len()) } else { part(x).cmp(&part(y)) }
        }
    })
}

/// Porownuje dwa numery wersji; nierozpoznane uznaje za najstarsze.
pub fn compare_versions(a: &str, b: &str) -> Ordering {
    match (parse(a), parse(b)) {
        (Some(a), Some(b)) => compare(&a, &b),
        (a, b) => a.is_some().cmp(&b.is_some()),
    }
}

/// Czy wersja spelnia warunek Fabrica, np. ">=1.2 <2", "0.6.x", "~1.21". Niezrozumialy warunek przepuszczamy.
fn allows(range: &str, version: &str) -> bool {
    let Some(have) = parse(version) else { return true };
    range.split_whitespace().all(|part| {
        let digits = part.trim_start_matches(['>', '<', '=', '~', '^']);
        let op = &part[..part.len() - digits.len()];
        let bare = digits.split('+').next().unwrap_or_default();
        let wild: Vec<&str> = bare.split('.').take_while(|p| !matches!(*p, "x" | "X" | "*")).collect();
        if wild.len() < bare.split('.').count() {
            return wild.iter().enumerate().all(|(i, p)| p.parse().map_or(true, |n: u64| have.0.get(i).copied().unwrap_or(0) == n));
        }
        let Some(want) = parse(digits) else { return true };
        let o = compare(&have, &want);
        let same = |n: usize| (0..n).all(|i| have.0.get(i).copied().unwrap_or(0) == want.0.get(i).copied().unwrap_or(0));
        match op {
            ">=" => o.is_ge(),
            "<=" => o.is_le(),
            ">" => o.is_gt(),
            "<" => o.is_lt(),
            "~" => o.is_ge() && same(2),
            "^" => o.is_ge() && same(1),
            "" | "=" => o.is_eq(),
            _ => true,
        }
    })
}

/// Dostarcza je gra albo loader, nie osobny mod.
fn built_in(id: &str) -> bool {
    matches!(id, "minecraft" | "java" | "fabricloader" | "fabric-loader" | "quilt_loader" | "forge" | "neoforge" | "fml" | "mixinextras" | "mcp")
}

/// Sprawdza wlaczone mody. `mods`: (plik, tytul, czy wlaczony). `game_version` puste = nie sprawdzaj wersji gry.
pub fn check(dir: &Path, mods: &[(String, String, bool)], loader: &str, game_version: &str) -> Vec<Problem> {
    let read: Vec<Option<JarInfo>> = std::thread::scope(|s| {
        let n = std::thread::available_parallelism().map_or(4, |n| n.get()).min(8);
        let parts: Vec<_> = mods
            .chunks(mods.len().div_ceil(n).max(1))
            .map(|part| s.spawn(move || part.iter().map(|(f, _, _)| info(&dir.join(f), loader)).collect::<Vec<_>>()))
            .collect();
        parts.into_iter().flat_map(|h| h.join().unwrap_or_default()).collect()
    });
    let rows: Vec<_> = mods.iter().zip(read).collect();
    let mut provided = HashSet::new();
    let mut off: HashSet<String> = HashSet::new();
    for ((_, _, on), jar) in &rows {
        let target = if *on { &mut provided } else { &mut off };
        target.extend(jar.iter().flat_map(|j| j.provides.iter().cloned()));
    }
    let mut versions: HashMap<&str, &str> = HashMap::new();
    for jar in rows.iter().filter(|((_, _, on), _)| *on).filter_map(|(_, j)| j.as_ref()) {
        for (id, v) in &jar.versions {
            // loader bierze najnowsza z kilku kopii tej samej biblioteki
            let newer = versions.get(id.as_str()).is_none_or(|old| match (parse(v), parse(old)) {
                (Some(a), Some(b)) => compare(&a, &b).is_gt(),
                _ => false,
            });
            if newer {
                versions.insert(id, v);
            }
        }
    }
    if !game_version.is_empty() {
        versions.insert("minecraft", game_version);
    }
    // Sinytra Connector pozwala uruchamiac mody Fabric na Forge i NeoForge
    let connector = provided.contains("connector") || provided.contains("connectormod");
    let mut out = Vec::new();
    let mut owners: HashMap<&str, &str> = HashMap::new();
    for ((file, title, on), jar) in &rows {
        if !on {
            continue;
        }
        let mut add = |kind, what: &str| out.push(Problem { kind, title: title.clone(), file: file.clone(), what: what.into() });
        let Some(jar) = jar else {
            add("broken", "");
            continue;
        };
        let fits = jar.loaders.is_empty()
            || jar.loaders.contains(&loader)
            || loader == "quilt" && jar.loaders.contains(&"fabric")
            || loader == "neoforge" && jar.loaders.contains(&"forge")
            || connector;
        if !fits {
            add("loader", &jar.loaders.join(", "));
            continue;
        }
        for id in &jar.ids {
            if let Some(other) = owners.insert(id, title) {
                add("duplicate", other);
            }
        }
        if loader == "fabric" {
            for (id, any) in &jar.ranges {
                if let Some(v) = versions.get(id.as_str()).filter(|v| !any.is_empty() && !any.iter().any(|r| allows(r, v))) {
                    add("version", &format!("{id} {} ({v})", any.join(" / ")));
                }
            }
        }
        let mut seen = HashSet::new();
        for need in jar.needs.iter().filter(|n| seen.insert(n.as_str()) && !built_in(n) && !provided.contains(*n)) {
            // stare mody Fabric pisza "fabric" zamiast "fabric-api"
            if need == "fabric" && (provided.contains("fabric-api") || provided.contains("fabric-api-base")) {
                continue;
            }
            add(if off.contains(need) { "disabled" } else { "missing" }, need);
        }
    }
    out
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use std::io::Write;

    pub fn jar(files: &[(&str, &[u8])]) -> Vec<u8> {
        let mut z = zip::ZipWriter::new(Cursor::new(Vec::new()));
        for (name, body) in files {
            z.start_file(*name, zip::write::SimpleFileOptions::default()).unwrap();
            z.write_all(body).unwrap();
        }
        z.finish().unwrap().into_inner()
    }

    fn kinds(dir: &Path, mods: &[(&str, bool)], loader: &str) -> Vec<(&'static str, String, String)> {
        let mods: Vec<_> = mods.iter().map(|(f, on)| (f.to_string(), f.to_string(), *on)).collect();
        check(dir, &mods, loader, "1.21.1").into_iter().map(|p| (p.kind, p.file, p.what)).collect()
    }

    #[test]
    fn finds_problems() {
        let dir = std::env::temp_dir().join(format!("zorza-jar-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let put = |n: &str, b: &[u8]| std::fs::write(dir.join(n), b).unwrap();
        let inner = jar(&[("fabric.mod.json", br#"{"id":"lib-core"}"#)]);
        put("lib.jar", &jar(&[("fabric.mod.json", br#"{"id":"lib","jars":[{"file":"in/core.jar"}]}"#), ("in/core.jar", &inner)]));
        put("a.jar", &jar(&[("fabric.mod.json", b"{\"id\":\"a\",\"description\":\"dwie\nlinie\",\"depends\":{\"minecraft\":\"*\",\"lib-core\":\"*\"}}")]));
        put("a2.jar", &jar(&[("fabric.mod.json", br#"{"id":"a"}"#)]));
        put("zly.jar", b"to nie zip");
        put("f.jar", &jar(&[("META-INF/mods.toml", b"[[mods]]\nmodId=\"f\"\n[[dependencies.f]]\nmodId=\"forge\"\nmandatory=true\n[[dependencies.f]]\nmodId=\"g\"\nmandatory=true\n[[dependencies.f]]\nmodId=\"h\"\nmandatory=false\n")]));
        assert_eq!(kinds(&dir, &[("a.jar", true), ("lib.jar", true)], "fabric"), vec![]);
        assert_eq!(kinds(&dir, &[("a.jar", true)], "fabric"), vec![("missing", "a.jar".into(), "lib-core".into())]);
        assert_eq!(kinds(&dir, &[("a.jar", true), ("lib.jar", false)], "quilt"), vec![("disabled", "a.jar".into(), "lib-core".into())]);
        assert_eq!(kinds(&dir, &[("a2.jar", true), ("a.jar", true), ("lib.jar", true)], "fabric"), vec![("duplicate", "a.jar".into(), "a2.jar".into())]);
        assert_eq!(kinds(&dir, &[("zly.jar", true), ("f.jar", true)], "fabric"), vec![("broken", "zly.jar".into(), "".into()), ("loader", "f.jar".into(), "forge".into())]);
        assert_eq!(kinds(&dir, &[("f.jar", true)], "forge"), vec![("missing", "f.jar".into(), "g".into())]);
        put("i.jar", &jar(&[("fabric.mod.json", br#"{"id":"i","depends":{"s":["0.6.x","0.8.15"],"minecraft":"~1.21"}}"#)]));
        put("s.jar", &jar(&[("fabric.mod.json", br#"{"id":"s","version":"0.8.15+mc1.21.1"}"#)]));
        put("s2.jar", &jar(&[("fabric.mod.json", br#"{"id":"s","version":"0.8.16","depends":{"minecraft":">=26.1"}}"#)]));
        assert_eq!(kinds(&dir, &[("i.jar", true), ("s.jar", true)], "fabric"), vec![]);
        assert_eq!(kinds(&dir, &[("i.jar", true), ("s2.jar", true)], "fabric"), vec![
            ("version", "i.jar".into(), "s 0.6.x / 0.8.15 (0.8.16)".into()),
            ("version", "s2.jar".into(), "minecraft >=26.1 (1.21.1)".into()),
        ]);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn version_ranges() {
        for (range, version, ok) in [
            ("*", "1.0", true), (">=1.21 <1.21.2", "1.21.1", true), (">=1.21 <1.21.2", "1.21.2", false), ("1.21.x", "1.21.4", true),
            ("1.21.x", "1.20.4", false), ("~1.21.1", "1.21.4", true), ("^1.2", "2.0", false), ("1.21", "1.21.0", true),
            (">=0.5-", "0.5-beta.1", true), (">=0.5", "0.5-beta.1", false), (">0.5-beta.2", "0.5-beta.10", true), ("${v}", "1", true), (">=1", "dziwna", true),
        ] {
            assert_eq!(allows(range, version), ok, "{range} {version}");
        }
    }
}
