//! The order of a playlist, between here and the account. YouTube puts an added song at the end, the app on top:
//! each side's order is compared with the account's at the last sync, and the side that changed wins.

use std::collections::{HashMap, HashSet};

/// The order both sides should have. `local` and `remote`: the songs now on each side; `base`: the account's order
/// at the last sync (`None`: never kept); `fresh`: the songs added on the account since.
pub fn target(local: &[String], remote: &[String], base: Option<&[String]>, fresh: &HashSet<String>) -> Vec<String> {
    let remote = newest_first(remote, fresh);
    match base {
        Some(base) if changed(local, base) => merge(local, &remote),
        _ => merge(&remote, local),
    }
}

/// Whether the songs of `list` that `base` also has are in another order.
pub fn changed(list: &[String], base: &[String]) -> bool {
    let (a, b): (HashSet<&String>, HashSet<&String>) = (list.iter().collect(), base.iter().collect());
    !list.iter().filter(|k| b.contains(k)).eq(base.iter().filter(|k| a.contains(k)))
}

/// The songs YouTube put at the end (oldest first) go on top, the latest first, as when added in the app.
fn newest_first(remote: &[String], fresh: &HashSet<String>) -> Vec<String> {
    let tail = remote.iter().rev().take_while(|k| fresh.contains(*k)).count();
    if tail == remote.len() {
        return remote.to_vec();
    }
    let (kept, added) = remote.split_at(remote.len() - tail);
    added.iter().rev().chain(kept).cloned().collect()
}

/// `first`, with what only `second` has put after the same song as in `second` (on top if it's before them all).
pub fn merge(first: &[String], second: &[String]) -> Vec<String> {
    let known: HashSet<&String> = first.iter().collect();
    let mut top = Vec::new();
    let mut after: HashMap<&String, Vec<&String>> = HashMap::new();
    let mut anchor = None;
    for key in second {
        if known.contains(key) {
            anchor = Some(key);
        } else {
            match anchor {
                Some(anchor) => after.entry(anchor).or_default().push(key),
                None => top.push(key),
            }
        }
    }
    let mut out: Vec<String> = top.into_iter().cloned().collect();
    for key in first {
        out.push(key.clone());
        out.extend(after.remove(key).into_iter().flatten().cloned());
    }
    out
}

/// The fewest moves from `now` to `wanted` (the same songs), to make in this order: the song, and the one it goes
/// before (`None`: at the end).
pub fn moves(now: &[String], wanted: &[String]) -> Vec<(String, Option<String>)> {
    let place: HashMap<&String, usize> = now.iter().enumerate().map(|(i, k)| (k, i)).collect();
    let places: Vec<usize> = wanted.iter().filter_map(|k| place.get(k).copied()).collect();
    if places.len() != wanted.len() || wanted.len() != now.len() {
        return Vec::new();
    }
    // The longest run already in order stays where it is
    let mut ends: Vec<usize> = Vec::new();
    let mut previous = vec![None; places.len()];
    for i in 0..places.len() {
        let at = ends.partition_point(|&e| places[e] < places[i]);
        previous[i] = at.checked_sub(1).map(|p| ends[p]);
        if at == ends.len() { ends.push(i) } else { ends[at] = i }
    }
    let mut still = HashSet::new();
    let mut i = ends.last().copied();
    while let Some(k) = i {
        still.insert(k);
        i = previous[k];
    }
    (0..wanted.len()).rev().filter(|i| !still.contains(i)).map(|i| (wanted[i].clone(), wanted.get(i + 1).cloned())).collect()
}

/// `list` once `moves` are made.
pub fn moved(list: &[String], moves: &[(String, Option<String>)]) -> Vec<String> {
    let mut out = list.to_vec();
    for (key, before) in moves {
        out.retain(|k| k != key);
        let at = before.as_ref().and_then(|b| out.iter().position(|k| k == b)).unwrap_or(out.len());
        out.insert(at, key.clone());
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn l(keys: &str) -> Vec<String> {
        keys.chars().map(|c| c.to_string()).collect()
    }
    fn s(keys: &str) -> HashSet<String> {
        l(keys).into_iter().collect()
    }

    #[test]
    fn a_song_added_here_goes_on_top_there() {
        // "x" was sent: at the end on the account
        assert_eq!(target(&l("xabc"), &l("abc"), Some(&l("abc")), &s("")), l("xabc"));
        assert_eq!(moves(&l("abcx"), &l("xabc")), vec![("x".to_string(), Some("a".to_string()))]);
    }

    #[test]
    fn songs_added_there_come_on_top_the_latest_first() {
        assert_eq!(target(&l("abc"), &l("abcxy"), Some(&l("abc")), &s("xy")), l("yxabc"));
        // Already put on top by another device: left as they are
        assert_eq!(target(&l("abc"), &l("yxabc"), Some(&l("abc")), &s("xy")), l("yxabc"));
    }

    #[test]
    fn the_side_that_changed_wins() {
        assert_eq!(target(&l("cab"), &l("abc"), Some(&l("abc")), &s("")), l("cab"));
        assert_eq!(target(&l("abc"), &l("cab"), Some(&l("abc")), &s("")), l("cab"));
        assert_eq!(target(&l("cab"), &l("bca"), Some(&l("abc")), &s("")), l("cab"));
        // Never kept: the account's
        assert_eq!(target(&l("cab"), &l("abc"), None, &s("")), l("abc"));
    }

    #[test]
    fn what_one_side_lacks_keeps_its_neighbour() {
        assert_eq!(merge(&l("cab"), &l("axbyc")), l("caxby"));
        assert_eq!(merge(&l(""), &l("ab")), l("ab"));
        assert!(!changed(&l("xac"), &l("abc")));
    }

    #[test]
    fn moves_lead_to_the_wanted_order() {
        for (now, wanted) in [("abcdef", "fabcde"), ("abcdef", "fedcba"), ("abcdef", "bcdefa"), ("abcdef", "acbedf"), ("a", "a"), ("", "")] {
            let steps = moves(&l(now), &l(wanted));
            assert_eq!(moved(&l(now), &steps), l(wanted));
        }
        assert_eq!(moves(&l("abcdef"), &l("fabcde")).len(), 1);
        assert!(moves(&l("abc"), &l("abc")).is_empty());
    }
}
