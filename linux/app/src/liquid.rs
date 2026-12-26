//! The visual effects drawn by the graphics card (`liquid.wgsl`): the backdrops, the liquid glass of the panels, and
//! in the open player the light behind the cover and the wave of the sound, both following what is heard.
//!
//! The backdrops redraw by themselves (60 times a second) only while the player is open and a song plays. Without a
//! graphics card (iced's software renderer), these widgets draw nothing: the plain styles under them show.

use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use iced::advanced::widget::{Tree, tree};
use iced::advanced::{Layout, Widget, layout, mouse, renderer};
use iced::widget::shader::{self, Viewport};
use iced::widget::{Action, container, shader as shader_widget, stack};
use iced::{Color, Element, Event, Length, Rectangle, Size, Theme, Transformation, wgpu};
use miketune_core::spectrum::{BANDS, Tap};

use crate::{Message, style};

/// The cover in 8 × 8 colors: enough for a very blurred copy.
pub type Grid = [[f32; 4]; 64];

/// The setting "Visual effects".
static ON: AtomicBool = AtomicBool::new(true);

pub fn set_on(on: bool) {
    ON.store(on, Ordering::Relaxed);
}

pub fn on() -> bool {
    ON.load(Ordering::Relaxed)
}

const FRAME: Duration = Duration::from_millis(16);

/// What the widgets tell each other: where the backdrop and the cover are, and what the sound does.
struct Scene {
    body: Rectangle,
    art: Rectangle,
    lights: Lights,
}

static SCENE: Mutex<Scene> = Mutex::new(Scene { body: EMPTY, art: EMPTY, lights: Lights::new() });
const EMPTY: Rectangle = Rectangle { x: 0.0, y: 0.0, width: 0.0, height: 0.0 };

/// The sound as the lights follow it (Android's `BeatLights`).
struct Lights {
    bands: [f32; BANDS],
    crest: [f32; BANDS],
    bass: f32,
    kick: f32,
    /// From 0 (paused) to 1: the wave comes and goes in half a second.
    level: f32,
    last: Option<Instant>,
}

impl Lights {
    const fn new() -> Lights {
        Lights { bands: [0.0; BANDS], crest: [0.0; BANDS], bass: 0.0, kick: 0.0, level: 0.0, last: None }
    }

    /// `heard`: the bands now and the hit just passed, while a song plays here.
    fn step(&mut self, now: Instant, heard: Option<(&[f32; BANDS], f32)>) {
        let dt = self.last.map_or(1.0 / 30.0, |last| now.saturating_duration_since(last).as_secs_f32().clamp(0.0, 0.1));
        self.last = Some(now);
        // The smoothings are set for 30 steps a second, whatever the screen's rate
        let steps = dt * 30.0;
        let ease = |k: f32| 1.0 - (1.0 - k).powf(steps);
        let silence = [0.0; BANDS];
        let (bands, beat) = heard.unwrap_or((&silence, 0.0));
        for (smooth, v) in self.bands.iter_mut().zip(bands) {
            *smooth += (v - *smooth) * ease(if v > smooth { 0.55 } else { 0.14 });
        }
        self.level = if heard.is_some() { (self.level + dt * 2.0).min(1.0) } else { (self.level - dt * 2.0).max(0.0) };
        let low = self.bands[..6].iter().sum::<f32>() / 6.0 * self.level;
        self.bass += (low - self.bass) * ease(if low > self.bass { 0.6 } else { 0.15 });
        self.kick = (self.kick * 0.8f32.powf(steps)).max(beat);
        // Smoothed with its neighbours: a wave, not lone peaks
        for i in 0..BANDS {
            let (left, right) = (self.bands[i.saturating_sub(1)], self.bands[(i + 1).min(BANDS - 1)]);
            self.crest[i] = (left * 0.25 + self.bands[i] * 0.5 + right * 0.25) * self.level;
        }
    }

    fn calm(&self) -> bool {
        self.level <= 0.0 && self.bass < 0.002 && self.kick < 0.01
    }
}

/// How much the cover swells on a bass hit (less than on a phone: it's larger, and the title is right under it).
fn swell() -> f32 {
    let kick = SCENE.lock().unwrap().lights.kick;
    1.0 + 0.035 * kick * kick
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Backdrop,
    Glass,
    Player,
    GlassOnPlayer,
}

/// One of the shapes drawn by the shader.
#[derive(Clone)]
struct Pane {
    kind: Kind,
    radius: f32,
    bezel: f32,
    refraction: f32,
    tint: Color,
    cover: Color,
    grid: Option<Arc<Grid>>,
    /// The sound to follow (the open player's backdrop), and whether it plays.
    tap: Option<Arc<Tap>>,
    playing: bool,
}

impl Pane {
    fn new(kind: Kind, radius: f32) -> Pane {
        Pane { kind, radius, bezel: 20.0, refraction: 18.0, tint: Color::TRANSPARENT, cover: style::ROUX_NUIT, grid: None, tap: None, playing: false }
    }

    fn fill<'a>(self) -> Element<'a, Message> {
        shader_widget(self).width(Length::Fill).height(Length::Fill).into()
    }
}

/// The pages' backdrop (`radius`: the window's bottom corners).
pub fn backdrop<'a>(radius: f32) -> Element<'a, Message> {
    Pane::new(Kind::Backdrop, radius).fill()
}

/// The open player's backdrop.
pub fn player<'a>(radius: f32, cover: Color, grid: Option<Arc<Grid>>, tap: Option<Arc<Tap>>, playing: bool) -> Element<'a, Message> {
    Pane { cover, grid, tap, playing, ..Pane::new(Kind::Player, radius) }.fill()
}

/// `content` on a pane of liquid glass over the pages' backdrop (alone when the effects are off: the plain style of
/// its container shows).
pub fn glass<'a>(content: impl Into<Element<'a, Message>>, radius: f32, tint: Color) -> Element<'a, Message> {
    if !on() {
        return content.into();
    }
    stack![Pane { tint, ..Pane::new(Kind::Glass, radius) }.fill(), content.into()].width(Length::Fill).height(Length::Fill).into()
}

/// A page's panel: `content` kept inside its round corners, on glass.
pub fn panel<'a>(content: impl Into<Element<'a, Message>>) -> Element<'a, Message> {
    let content = container(content).width(Length::Fill).height(Length::Fill).padding(style::inset(24.0));
    container(glass(content, 24.0, style::white(0.05))).width(Length::Fill).height(Length::Fill).style(style::glass(24.0)).into()
}

/// The same over the open player's backdrop.
pub fn glass_on_player<'a>(content: impl Into<Element<'a, Message>>, radius: f32, tint: Color, cover: Color, grid: Option<Arc<Grid>>) -> Element<'a, Message> {
    if !on() {
        return content.into();
    }
    let pane = Pane { tint, cover, grid, ..Pane::new(Kind::GlassOnPlayer, radius) };
    stack![pane.fill(), content.into()].width(Length::Fill).height(Length::Fill).into()
}

/// What a pane remembers: whether the pointer was over it.
#[derive(Default)]
struct Over(bool);

impl shader::Program<Message> for Pane {
    type State = Over;
    type Primitive = Shape;

    fn update(&self, over: &mut Over, event: &Event, bounds: Rectangle, cursor: mouse::Cursor) -> Option<Action<Message>> {
        match (self.kind, event) {
            (Kind::Player, Event::Window(iced::window::Event::RedrawRequested(now))) => {
                let mut scene = SCENE.lock().unwrap();
                let lights = &mut scene.lights;
                // (several redraws can come for one frame)
                if lights.last.is_none_or(|last| now.saturating_duration_since(last) >= Duration::from_millis(5)) {
                    let mut bands = [0.0; BANDS];
                    let beat = self.tap.as_ref().filter(|_| self.playing).and_then(|tap| tap.heard(&mut bands));
                    lights.step(*now, beat.map(|beat| (&bands, beat)));
                }
                if self.playing || !lights.calm() {
                    return Some(Action::request_redraw_at(*now + FRAME));
                }
                lights.last = None;
                None
            }
            (Kind::Glass | Kind::GlassOnPlayer, Event::Mouse(mouse::Event::CursorMoved { .. } | mouse::Event::CursorLeft)) => {
                let here = cursor.land().is_over(bounds);
                let was = std::mem::replace(&mut over.0, here);
                (here || was).then(Action::request_redraw)
            }
            _ => None,
        }
    }

    fn draw(&self, _over: &Over, cursor: mouse::Cursor, bounds: Rectangle) -> Shape {
        if matches!(self.kind, Kind::Backdrop | Kind::Player) {
            SCENE.lock().unwrap().body = bounds;
        }
        Shape { pane: self.clone(), place: bounds, // (over a button of the pane, iced lifts the pointer above what's under it)
            pointer: cursor.land().position_over(bounds), slot: AtomicUsize::new(0) }
    }

    fn mouse_interaction(&self, _over: &Over, _bounds: Rectangle, _cursor: mouse::Cursor) -> mouse::Interaction {
        mouse::Interaction::None
    }
}

/// A [`Pane`] ready to draw.
struct Shape {
    pane: Pane,
    /// Its place before any animation moves it.
    place: Rectangle,
    pointer: Option<iced::Point>,
    /// Its uniforms, among the ones of this frame.
    slot: AtomicUsize,
}

impl std::fmt::Debug for Shape {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{:?} at {:?}", self.pane.kind, self.place)
    }
}

/// The number of `f32` of the shader's `Pane`.
const FLOATS: usize = (11 + 10 + 64) * 4;

/// The cover's color made bright, for the wave.
fn bright(color: Color) -> Color {
    let max = color.r.max(color.g).max(color.b).max(0.001);
    let min = color.r.min(color.g).min(color.b);
    let saturation = ((max - min) / max * 0.9).min(0.75);
    let channel = |c: f32| {
        let toward = if max > min { (max - c) / (max - min) } else { 0.0 };
        0.95 * (1.0 - saturation * toward)
    };
    Color::from_rgb(channel(color.r), channel(color.g), channel(color.b))
}

impl Shape {
    fn uniforms(&self, bounds: &Rectangle, scale: f32, srgb: bool, scene: &Scene) -> [f32; FLOATS] {
        let pane = &self.pane;
        let kind = match pane.kind {
            Kind::Backdrop => 0.0,
            Kind::Glass => 1.0,
            Kind::Player => 2.0,
            Kind::GlassOnPlayer => 3.0,
        };
        let bottom_only = matches!(pane.kind, Kind::Backdrop | Kind::Player);
        let rectangle = |r: &Rectangle| [r.x, r.y, r.width, r.height];
        let color = |c: Color| [c.r, c.g, c.b, c.a];
        let lights = &scene.lights;
        let head = [
            [scale, srgb as u8 as f32, kind, if pane.grid.is_some() { 1.0 } else { 0.0 }],
            rectangle(bounds),
            rectangle(&scene.body),
            [bounds.x - self.place.x, bounds.y - self.place.y, pane.radius, bottom_only as u8 as f32],
            [pane.bezel, pane.refraction, 0.0, 0.0],
            color(pane.tint),
            color(pane.cover),
            color(bright(pane.cover)),
            rectangle(&scene.art),
            [lights.bass, lights.kick, 0.0, 0.0],
            // (moved with the pane: a scrolled list gives the pointer in its own places)
            self.pointer.map_or([0.0; 4], |p| [p.x + bounds.x - self.place.x, p.y + bounds.y - self.place.y, 1.0, 0.0]),
        ];
        let mut all = [0f32; FLOATS];
        let grid = pane.grid.as_deref().map(|g| g.as_flattened()).unwrap_or(&[]);
        for (to, from) in all.iter_mut().zip(head.as_flattened().iter().chain(&lights.crest).chain(grid)) {
            *to = *from;
        }
        all
    }
}

/// The shader, and a block of uniforms per shape of the frame.
struct Pipeline {
    pipeline: wgpu::RenderPipeline,
    layout: wgpu::BindGroupLayout,
    slots: Vec<(wgpu::Buffer, wgpu::BindGroup)>,
    used: usize,
    srgb: bool,
}

impl shader::Pipeline for Pipeline {
    fn new(device: &wgpu::Device, _queue: &wgpu::Queue, format: wgpu::TextureFormat) -> Pipeline {
        let module = device.create_shader_module(wgpu::ShaderModuleDescriptor { label: Some("liquid"), source: wgpu::ShaderSource::Wgsl(include_str!("liquid.wgsl").into()) });
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("liquid"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Buffer { ty: wgpu::BufferBindingType::Uniform, has_dynamic_offset: false, min_binding_size: None },
                count: None,
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor { label: Some("liquid"), bind_group_layouts: &[&layout], push_constant_ranges: &[] });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("liquid"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState { module: &module, entry_point: Some("vertex"), compilation_options: Default::default(), buffers: &[] },
            fragment: Some(wgpu::FragmentState {
                module: &module,
                entry_point: Some("fragment"),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format, blend: Some(wgpu::BlendState::PREMULTIPLIED_ALPHA_BLENDING), write_mask: wgpu::ColorWrites::ALL })],
            }),
            primitive: Default::default(),
            depth_stencil: None,
            multisample: Default::default(),
            multiview: None,
            cache: None,
        });
        Pipeline { pipeline, layout, slots: Vec::new(), used: 0, srgb: format.is_srgb() }
    }

    fn trim(&mut self) {
        self.used = 0;
    }
}

impl shader::Primitive for Shape {
    type Pipeline = Pipeline;

    fn prepare(&self, pipeline: &mut Pipeline, device: &wgpu::Device, queue: &wgpu::Queue, bounds: &Rectangle, viewport: &Viewport) {
        let floats = self.uniforms(bounds, viewport.scale_factor(), pipeline.srgb, &SCENE.lock().unwrap());
        let mut bytes = [0u8; FLOATS * 4];
        for (to, from) in bytes.as_chunks_mut::<4>().0.iter_mut().zip(floats) {
            *to = from.to_ne_bytes();
        }
        if pipeline.used == pipeline.slots.len() {
            let buffer = device.create_buffer(&wgpu::BufferDescriptor { label: Some("liquid"), size: bytes.len() as u64, usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false });
            let group = device.create_bind_group(&wgpu::BindGroupDescriptor { label: Some("liquid"), layout: &pipeline.layout, entries: &[wgpu::BindGroupEntry { binding: 0, resource: buffer.as_entire_binding() }] });
            pipeline.slots.push((buffer, group));
        }
        queue.write_buffer(&pipeline.slots[pipeline.used].0, 0, &bytes);
        self.slot.store(pipeline.used, Ordering::Relaxed);
        pipeline.used += 1;
    }

    fn draw(&self, pipeline: &Pipeline, pass: &mut wgpu::RenderPass<'_>) -> bool {
        pass.set_pipeline(&pipeline.pipeline);
        pass.set_bind_group(0, &pipeline.slots[self.slot.load(Ordering::Relaxed)].1, &[]);
        pass.draw(0..3, 0..1);
        true
    }
}

/// The open player's cover: tells where it is (the light comes out from behind it), and swells on the bass hits.
pub struct Pulse<'a>(container::Container<'a, Message>);

pub fn pulse<'a>(cover: container::Container<'a, Message>) -> Element<'a, Message> {
    Element::new(Pulse(cover))
}

/// iced's own container, seen as a widget.
type Inner<'a> = dyn Widget<Message, Theme, iced::Renderer> + 'a;

impl Pulse<'_> {
    fn inner(&self) -> &Inner<'_> {
        &self.0
    }
}

impl Widget<Message, Theme, iced::Renderer> for Pulse<'_> {
    fn tag(&self) -> tree::Tag {
        self.inner().tag()
    }

    fn state(&self) -> tree::State {
        self.inner().state()
    }

    fn children(&self) -> Vec<Tree> {
        self.inner().children()
    }

    fn diff(&self, tree: &mut Tree) {
        self.inner().diff(tree);
    }

    fn size(&self) -> Size<Length> {
        self.inner().size()
    }

    fn layout(&mut self, tree: &mut Tree, renderer: &iced::Renderer, limits: &layout::Limits) -> layout::Node {
        let inner: &mut dyn Widget<Message, Theme, iced::Renderer> = &mut self.0;
        inner.layout(tree, renderer, limits)
    }

    fn draw(&self, tree: &Tree, renderer: &mut iced::Renderer, theme: &Theme, style: &renderer::Style, layout: Layout<'_>, cursor: mouse::Cursor, viewport: &Rectangle) {
        use iced::advanced::Renderer as _;
        let bounds = layout.bounds();
        SCENE.lock().unwrap().art = bounds;
        let (scale, center) = (if on() { swell() } else { 1.0 }, bounds.center());
        let grown = Transformation::translate(center.x, center.y) * Transformation::scale(scale) * Transformation::translate(-center.x, -center.y);
        renderer.with_transformation(grown, |renderer| self.inner().draw(tree, renderer, theme, style, layout, cursor, &viewport.expand(bounds.width * 0.1)));
    }
}

/// The colors for [`Grid`]: the cover a little more saturated, so that its light keeps its colors once blurred.
pub fn grid(picture: &image::DynamicImage) -> Grid {
    let small = picture.resize_to_fill(8, 8, image::imageops::FilterType::Triangle).to_rgb8();
    let mut grid = [[0.0; 4]; 64];
    for (to, pixel) in grid.iter_mut().zip(small.pixels()) {
        let [r, g, b] = pixel.0.map(|c| c as f32 / 255.0);
        let gray = 0.213 * r + 0.715 * g + 0.072 * b;
        *to = [r, g, b, 1.0].map(|c| (gray + (c - gray) * 1.35).clamp(0.0, 1.0));
        to[3] = 1.0;
    }
    grid
}

/// A song that seems to play, for the pictures of the tests.
#[cfg(test)]
pub fn pretend() {
    let bands: [f32; BANDS] = std::array::from_fn(|i| 0.75 - 0.012 * i as f32 + 0.12 * (i as f32 * 1.3).sin());
    let mut scene = SCENE.lock().unwrap();
    // (ahead of the clock: the redraw of the picture doesn't let it fall)
    let start = Instant::now() + Duration::from_secs(5);
    for frame in 0..60 {
        scene.lights.step(start + FRAME * frame, Some((&bands, if frame == 58 { 1.0 } else { 0.0 })));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use iced::widget::shader::{Pipeline as _, Primitive as _};

    const SIZE: (u32, u32) = (1280, 800);

    /// Draws shapes as iced does, and reads the picture back.
    fn drawn(shapes: &[(Pane, Rectangle, Option<iced::Point>)]) -> Option<image::RgbaImage> {
        let runtime = tokio::runtime::Builder::new_current_thread().build().unwrap();
        let instance = wgpu::Instance::default();
        let adapter = runtime.block_on(instance.request_adapter(&Default::default())).ok()?;
        let (device, queue) = runtime.block_on(adapter.request_device(&Default::default())).ok()?;
        let format = wgpu::TextureFormat::Rgba8UnormSrgb;
        let extent = wgpu::Extent3d { width: SIZE.0, height: SIZE.1, depth_or_array_layers: 1 };
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: None,
            size: extent,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
            view_formats: &[],
        });
        let view = texture.create_view(&Default::default());
        let mut pipeline = Pipeline::new(&device, &queue, format);
        let viewport = Viewport::with_physical_size(Size::new(SIZE.0, SIZE.1), 1.0);
        let shapes: Vec<Shape> = shapes.iter().map(|(pane, place, pointer)| Shape { pane: pane.clone(), place: *place, pointer: *pointer, slot: AtomicUsize::new(0) }).collect();
        for shape in &shapes {
            shape.prepare(&mut pipeline, &device, &queue, &shape.place, &viewport);
        }
        let row = (SIZE.0 * 4).next_multiple_of(256);
        let buffer = device.create_buffer(&wgpu::BufferDescriptor { label: None, size: (row * SIZE.1) as u64, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false });
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: None,
                color_attachments: &[Some(wgpu::RenderPassColorAttachment { view: &view, depth_slice: None, resolve_target: None, ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT), store: wgpu::StoreOp::Store } })],
                depth_stencil_attachment: None,
                timestamp_writes: None,
                occlusion_query_set: None,
            });
            for shape in &shapes {
                let r = shape.place;
                pass.set_viewport(r.x, r.y, r.width, r.height, 0.0, 1.0);
                assert!(shape.draw(&pipeline, &mut pass));
            }
        }
        encoder.copy_texture_to_buffer(
            texture.as_image_copy(),
            wgpu::TexelCopyBufferInfo { buffer: &buffer, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(row), rows_per_image: None } },
            extent,
        );
        queue.submit([encoder.finish()]);
        buffer.slice(..).map_async(wgpu::MapMode::Read, |r| r.unwrap());
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        let bytes = buffer.slice(..).get_mapped_range().to_vec();
        image::RgbaImage::from_raw(SIZE.0, SIZE.1, bytes)
    }

    fn rectangle(x: f32, y: f32, width: f32, height: f32) -> Rectangle {
        Rectangle { x, y, width, height }
    }

    /// Both screens' effects, without a window. `MIKETUNE_SHOTS=<folder>`: the pictures are kept there.
    /// (Needs a graphics card or a software Vulkan: skipped without one.)
    #[test]
    fn the_effects_draw() {
        let body = rectangle(0.0, 36.0, 1280.0, 764.0);
        let art = rectangle(85.0, 90.0, 430.0, 430.0);
        let mut lights = Lights::new();
        let bands: [f32; BANDS] = std::array::from_fn(|i| 0.75 - 0.012 * i as f32 + 0.12 * (i as f32 * 1.3).sin());
        let start = Instant::now();
        for frame in 0..60 {
            lights.step(start + FRAME * frame, Some((&bands, if frame == 58 { 1.0 } else { 0.0 })));
        }
        assert!(lights.kick > 0.8 && lights.crest[0] > 0.5);
        *SCENE.lock().unwrap() = Scene { body, art, lights };

        let glass = |radius, tint| Pane { tint, ..Pane::new(Kind::Glass, radius) };
        let pages = [
            (Pane::new(Kind::Backdrop, 15.0), body, None),
            (glass(30.0, Color::from_rgba8(0x10, 0x0D, 0x0B, 0.4)), rectangle(12.0, 48.0, 236.0, 648.0), None),
            (glass(24.0, style::white(0.05)), rectangle(256.0, 48.0, 1012.0, 648.0), Some(iced::Point::new(900.0, 100.0))),
            (glass(28.0, Color::from_rgba8(0x2E, 0x52, 0x78, 0.5)), rectangle(12.0, 708.0, 1256.0, 80.0), None),
        ];
        let Some(pages) = drawn(&pages) else { return };

        let cover = Color::from_rgb8(0x2E, 0x52, 0x78);
        let colors = image::RgbImage::from_fn(64, 64, |x, y| image::Rgb([(x * 4) as u8, 90, (255 - y * 3) as u8]));
        let colors = Some(Arc::new(grid(&colors.into())));
        let open = [
            (Pane { cover, grid: colors.clone(), ..Pane::new(Kind::Player, 15.0) }, body, None),
            (Pane { cover, grid: colors, tint: Color { a: 0.24, ..Color::BLACK }, ..Pane::new(Kind::GlassOnPlayer, 28.0) }, rectangle(610.0, 130.0, 640.0, 640.0), None),
        ];
        let open = drawn(&open).unwrap();
        if let Some(folder) = std::env::var_os("MIKETUNE_SHOTS") {
            pages.save(std::path::Path::new(&folder).join("pages.png")).unwrap();
            open.save(std::path::Path::new(&folder).join("player.png")).unwrap();
        }
        // Outside the window's round corners: nothing; inside: opaque
        assert_eq!(pages.get_pixel(0, 799).0[3], 0);
        assert_eq!(pages.get_pixel(640, 400).0[3], 255);
        // The light around the cover is brighter than the backdrop far from it
        let bright = |x, y| open.get_pixel(x, y).0[..3].iter().map(|c| *c as u32).sum::<u32>();
        assert!(bright(70, 300) > bright(1265, 300) + 60, "{} {}", bright(70, 300), bright(1265, 300));
        // The wave shows at the bottom
        assert!(bright(300, 700) != bright(300, 530));
    }

    #[test]
    fn the_wave_calms_down() {
        let mut lights = Lights::new();
        let start = Instant::now();
        lights.step(start, Some((&[0.8; BANDS], 1.0)));
        for frame in 1..240 {
            lights.step(start + FRAME * frame, None);
        }
        assert!(lights.calm());
    }

    #[test]
    fn the_wave_is_bright() {
        let color = bright(Color::from_rgb(0.1, 0.2, 0.4));
        assert!((color.b - 0.95).abs() < 1e-4 && color.r < color.g && color.g < color.b);
    }
}
