//! Recognizes an audio file: decodes 12 s from its 40th second, as the microphone would give them.
//! `cargo run -p miketune-core --example recognize -- <file>`

use gstreamer as gst;
use gstreamer::prelude::*;
use gstreamer_app as gst_app;
use miketune_core::recognize::{RATE, Signature, recognize};

#[tokio::main]
async fn main() {
    let path = std::env::args().nth(1).expect("a file");
    gst::init().unwrap();
    let pipeline = gst::parse::launch(&format!(
        "filesrc location=\"{path}\" ! decodebin ! audioconvert ! audioresample ! audio/x-raw,format=S16LE,channels=1,rate={RATE} ! appsink name=sink sync=false"
    ))
    .unwrap()
    .downcast::<gst::Pipeline>()
    .unwrap();
    let sink = pipeline.by_name("sink").unwrap().downcast::<gst_app::AppSink>().unwrap();
    pipeline.set_state(gst::State::Playing).unwrap();
    let mut pcm: Vec<i16> = Vec::new();
    while pcm.len() < RATE * 52 {
        let Ok(sample) = sink.pull_sample() else { break };
        let map = sample.buffer().unwrap().map_readable().unwrap();
        pcm.extend(map.chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]])));
    }
    pipeline.set_state(gst::State::Null).unwrap();
    let extract = &pcm[(RATE * 40).min(pcm.len())..pcm.len().min(RATE * 52)];
    let mut signature = Signature::default();
    signature.feed(extract);
    println!("{} ms, {} bytes", signature.duration_ms(), signature.binary().len());
    println!("{:?}", recognize(&reqwest::Client::new(), &signature.uri(), signature.duration_ms()).await);
}
