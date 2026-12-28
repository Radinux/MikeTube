//! The order the queue plays in: what was heard, what was asked to play next, and the changes made to the queue.

use crate::music::Track;

/// What the queue remembers besides its songs. Songs are known by their id: their places move.
#[derive(Debug, Default)]
pub struct Order {
    /// The songs started, the playing one last.
    past: Vec<String>,
    /// "Play next": the songs asked for, first to play first (shuffle takes them before any other).
    next: Vec<String>,
}

impl Order {
    /// Another queue.
    pub fn reset(&mut self) {
        self.past.clear();
        self.next.clear();
    }

    pub fn started(&mut self, id: &str) {
        self.next.retain(|n| n != id);
        self.past.retain(|p| p != id);
        self.past.push(id.to_string());
    }

    /// The place of the song after the one at `i`; `None`: the queue is over. Shuffle plays each song once before
    /// any comes back. `random(n)`: from 0 to n - 1.
    pub fn after(&mut self, queue: &[Track], i: usize, shuffle: bool, repeat: bool, random: impl Fn(usize) -> usize) -> Option<usize> {
        if queue.is_empty() {
            return None;
        }
        if !shuffle || queue.len() == 1 {
            return if i + 1 < queue.len() { Some(i + 1) } else { repeat.then_some(0) };
        }
        if let Some(asked) = self.next.iter().find_map(|id| queue.iter().enumerate().position(|(at, t)| at != i && t.id == *id)) {
            return Some(asked);
        }
        let fresh = |past: &[String]| (0..queue.len()).filter(|at| *at != i && !past.contains(&queue[*at].id)).collect::<Vec<usize>>();
        let mut left = fresh(&self.past);
        if left.is_empty() && repeat {
            // All heard: another round
            self.past.retain(|id| *id == queue[i].id);
            left = fresh(&self.past);
        }
        (!left.is_empty()).then(|| left[random(left.len()).min(left.len() - 1)])
    }

    /// The place of the song before: in shuffle, the one really heard before.
    pub fn before(&mut self, queue: &[Track], i: usize, shuffle: bool) -> Option<usize> {
        if !shuffle {
            return i.checked_sub(1);
        }
        let current = &queue.get(i)?.id;
        self.past.retain(|id| id != current);
        while let Some(id) = self.past.last() {
            if let Some(at) = queue.iter().position(|t| t.id == *id) {
                return Some(at);
            }
            self.past.pop();
        }
        None
    }

    /// Puts `track` right after the playing song (moved there if the queue has it already).
    pub fn play_next(&mut self, queue: &mut Vec<Track>, index: &mut usize, track: Track) {
        if queue.get(*index).is_some_and(|t| t.id == track.id) {
            return;
        }
        if let Some(at) = queue.iter().position(|t| t.id == track.id) {
            remove(queue, index, at);
        }
        self.next.retain(|id| *id != track.id);
        self.next.insert(0, track.id.clone());
        queue.insert((*index + 1).min(queue.len()), track);
    }
}

/// Takes the song at `at` out of the queue, never the playing one. True if it's gone.
pub fn remove(queue: &mut Vec<Track>, index: &mut usize, at: usize) -> bool {
    if at == *index || at >= queue.len() {
        return false;
    }
    queue.remove(at);
    if at < *index {
        *index -= 1;
    }
    true
}

/// Moves the song at `from` to the place `to`; the playing one stays the playing one.
pub fn shift(queue: &mut Vec<Track>, index: &mut usize, from: usize, to: usize) {
    if from >= queue.len() || to >= queue.len() {
        return;
    }
    let track = queue.remove(from);
    queue.insert(to, track);
    *index = match *index {
        i if i == from => to,
        i if from < i && i <= to => i - 1,
        i if to <= i && i < from => i + 1,
        i => i,
    };
}

#[cfg(test)]
mod tests {
    use super::*;

    fn queue(ids: &str) -> Vec<Track> {
        ids.chars().map(|c| Track { id: c.to_string(), ..Track::default() }).collect()
    }

    fn ids(queue: &[Track]) -> String {
        queue.iter().map(|t| t.id.as_str()).collect()
    }

    #[test]
    fn in_order() {
        let (q, mut order) = (queue("abc"), Order::default());
        assert_eq!(order.after(&q, 0, false, false, |_| 0), Some(1));
        assert_eq!(order.after(&q, 2, false, false, |_| 0), None);
        assert_eq!(order.after(&q, 2, false, true, |_| 0), Some(0));
        assert_eq!(order.before(&q, 0, false), None);
        assert_eq!(order.before(&q, 2, false), Some(1));
    }

    #[test]
    fn moving_keeps_the_playing_song() {
        for (from, to) in (0..5).flat_map(|from| (0..5).map(move |to| (from, to))) {
            for playing in 0..5 {
                let (mut q, mut index) = (queue("abcde"), playing);
                shift(&mut q, &mut index, from, to);
                assert_eq!(q[index].id, queue("abcde")[playing].id);
                assert_eq!(q[to].id, queue("abcde")[from].id);
            }
        }
    }

    #[test]
    fn shuffle_plays_each_song_once() {
        let (q, mut order) = (queue("abcdefgh"), Order::default());
        let (mut at, mut heard) = (3, vec![3]);
        order.started(&q[at].id);
        while let Some(next) = order.after(&q, at, true, false, |n| n / 2) {
            at = next;
            order.started(&q[at].id);
            heard.push(at);
        }
        heard.sort();
        assert_eq!(heard, (0..8).collect::<Vec<_>>());
        // Repeating: another round, not with the song that just played
        assert!(order.after(&q, at, true, true, |_| 0).is_some_and(|n| n != at));
    }

    #[test]
    fn shuffle_goes_back_to_what_was_heard() {
        let (q, mut order) = (queue("abcd"), Order::default());
        for id in ["a", "d", "b"] {
            order.started(id);
        }
        assert_eq!(order.before(&q, 1, true), Some(3));
        order.started("d");
        assert_eq!(order.before(&q, 3, true), Some(0));
        order.started("a");
        assert_eq!(order.before(&q, 0, true), None);
    }

    #[test]
    fn play_next_is_next() {
        let (mut q, mut order, mut index) = (queue("abcd"), Order::default(), 2);
        order.started("c");
        // Moved from before the playing song: its place follows
        order.play_next(&mut q, &mut index, queue("a").remove(0));
        assert_eq!((ids(&q).as_str(), index), ("bcad", 1));
        order.play_next(&mut q, &mut index, queue("x").remove(0));
        assert_eq!(ids(&q), "bcxad");
        // In shuffle too, the last asked first
        assert_eq!(order.after(&q, index, true, false, |_| 0), Some(2));
        order.started("x");
        assert_eq!(order.after(&q, 2, true, false, |_| 0), Some(3));
        // The playing song itself: nothing to do
        order.play_next(&mut q, &mut index, queue("c").remove(0));
        assert_eq!(ids(&q), "bcxad");
    }

    #[test]
    fn removing_keeps_the_playing_song() {
        let (mut q, mut index) = (queue("abcd"), 2);
        assert!(remove(&mut q, &mut index, 0));
        assert_eq!((ids(&q).as_str(), index), ("bcd", 1));
        assert!(!remove(&mut q, &mut index, 1));
        assert!(remove(&mut q, &mut index, 2));
        assert_eq!((ids(&q).as_str(), index), ("bc", 1));
    }
}
