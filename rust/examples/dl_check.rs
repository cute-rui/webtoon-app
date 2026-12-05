fn main() {
    let a: Vec<String> = std::env::args().collect();
    let args = format!("{{\"url\":\"{}\",\"path\":\"{}\"}}", a[1], a[2]);
    let out = webtoon_core::call("update.download", &args);
    let n = std::fs::metadata(&a[2]).map(|m| m.len()).unwrap_or(0);
    let part = std::path::Path::new(&format!("{}.part", a[2])).exists();
    println!("resp={out}\n落盘={n} 残留.part={part}");
}
