// The open player's effects (the Android app's LiquidWave and CoverLights).
//
// Colors are mixed as sRGB values (like Android), places are in logical pixels.

struct Pane {
    // The window's scale, 1 when the screen wants linear colors, the radius of the bottom corners, how much light
    screen: vec4<f32>,
    // Where this pane is (x, y, width, height), and the part of the window it fills once in place
    bounds: vec4<f32>,
    body: vec4<f32>,
    // How far an animation moves the pane from its place
    shift: vec4<f32>,
    // The cover's color, and the same one bright (the wave)
    cover: vec4<f32>,
    bright: vec4<f32>,
    // Where the cover is
    art: vec4<f32>,
    // Bass, the last hit, -, -
    beat: vec4<f32>,
    // The wave's heights (40, from 0 to 1), and the cover in 8 x 8 colors
    crest: array<vec4<f32>, 10>,
    grid: array<vec4<f32>, 64>,
}

@group(0) @binding(0) var<uniform> pane: Pane;

const NIGHT = vec3<f32>(0.0784, 0.0706, 0.0627);

@vertex
fn vertex(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    let corner = vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u));
    return vec4<f32>(corner * 2.0 - 1.0, 0.0, 1.0);
}

fn cell(x: i32, y: i32) -> vec3<f32> {
    return pane.grid[clamp(y, 0, 7) * 8 + clamp(x, 0, 7)].rgb;
}

// The cover, very blurred: its 64 colors, joined by a smooth curve (cubic B-spline).
fn blurred_cover(u: vec2<f32>) -> vec3<f32> {
    let g = clamp(u, vec2<f32>(0.0), vec2<f32>(1.0)) * 8.0 - 0.5;
    let base = floor(g);
    let f = g - base;
    let i = vec2<i32>(base);
    let w0 = (1.0 - f) * (1.0 - f) * (1.0 - f) / 6.0;
    let w1 = (4.0 - 6.0 * f * f + 3.0 * f * f * f) / 6.0;
    let w3 = f * f * f / 6.0;
    let w2 = 1.0 - w0 - w1 - w3;
    let wx = vec4<f32>(w0.x, w1.x, w2.x, w3.x);
    let wy = vec4<f32>(w0.y, w1.y, w2.y, w3.y);
    var sum = vec3<f32>(0.0);
    for (var y = 0; y < 4; y++) {
        for (var x = 0; x < 4; x++) {
            sum += cell(i.x + x - 1, i.y + y - 1) * wx[x] * wy[y];
        }
    }
    return sum;
}

// The cover's color going down to the night, and the light that comes out from behind the cover.
fn player(p: vec2<f32>) -> vec3<f32> {
    let t = clamp((p.y - pane.body.y) / pane.body.w, 0.0, 1.0);
    let top = mix(NIGHT, pane.cover.rgb, 0.75);
    let middle = mix(NIGHT, mix(pane.cover.rgb, NIGHT, 0.6), 0.8);
    var color = mix(top, middle, clamp(t / 0.6, 0.0, 1.0));
    color = mix(color, NIGHT, clamp((t - 0.6) / 0.4, 0.0, 1.0));
    if (pane.art.z > 1.0 && pane.screen.w > 0.0) {
        let hit = pane.beat.y * pane.beat.y;
        let grow = 1.22 * (1.0 + 0.05 * pane.beat.x + 0.07 * hit);
        let half_size = pane.art.zw * 0.5 * grow;
        let q = p - pane.art.xy - pane.art.zw * 0.5;
        // (the edge of a blurred square: a soft slope on both axes)
        let blur = vec2<f32>(pane.art.z * 0.17);
        let a = smoothstep(-blur, blur, half_size - abs(q));
        let light = a.x * a.y * min(0.72 + 0.18 * pane.beat.x + 0.1 * hit, 1.0) * pane.screen.w;
        if (light > 0.001) {
            color = mix(color, blurred_cover(q / (half_size * 2.0) + 0.5), light);
        }
    }
    return color;
}

fn height_of(i: i32) -> f32 {
    let at = clamp(i, 0, 39);
    return pane.crest[at / 4][at % 4];
}

// The wave's crest and its slope at `x` (from 0 to 1): the same curve as Android's, through the middles.
fn crest_at(x: f32) -> vec2<f32> {
    let u = clamp(x, 0.0, 1.0) * 39.0;
    let i = i32(floor(u + 0.5));
    let t = u - (f32(i) - 0.5);
    let a = height_of(i - 1);
    let b = height_of(i);
    let c = height_of(i + 1);
    return vec2<f32>(0.5 * (1.0 - t) * (1.0 - t) * a + (-t * t + t + 0.5) * b + 0.5 * t * t * c, (t - 1.0) * a + (1.0 - 2.0 * t) * b + t * c);
}

// The sound, as a wave of liquid glass along the bottom.
fn player_and_wave(p: vec2<f32>) -> vec3<f32> {
    let under = player(p);
    let high = pane.body.w * 0.34;
    let bottom = pane.body.y + pane.body.w;
    if (pane.screen.w <= 0.0 || p.y < bottom - high - 2.0) {
        return under;
    }
    let c = crest_at((p.x - pane.body.x) / pane.body.z);
    let y = bottom - (3.0 + c.x * (high - 3.0));
    let slope = -c.y * (high - 3.0) * 39.0 / pane.body.z;
    let d = (p.y - y) / sqrt(1.0 + slope * slope);
    if (d <= -1.0) {
        return under;
    }
    let out = normalize(vec2<f32>(slope, -1.0));
    let bend = pow(1.0 - clamp(d / 18.0, 0.0, 1.0), 2.5);
    let glass = player(p - out * bend * 16.0);
    let depth = clamp((p.y - y) / max(bottom - y, 1.0), 0.0, 1.0);
    var color = mix(glass * 0.92, pane.bright.rgb, 0.26 * (1.0 - depth));
    let rim = 1.0 - smoothstep(0.0, 3.0, d);
    color = mix(color, mix(vec3<f32>(1.0), pane.bright.rgb, 0.35), rim * 0.8);
    return mix(under, color, clamp(d + 1.0, 0.0, 1.0) * (1.0 - smoothstep(0.1, 1.0, depth)) * 0.9);
}

fn linear(c: vec3<f32>) -> vec3<f32> {
    let v = clamp(c, vec3<f32>(0.0), vec3<f32>(1.0));
    return select(pow((v + 0.055) / 1.055, vec3<f32>(2.4)), v / 12.92, v <= vec3<f32>(0.04045));
}

@fragment
fn fragment(@builtin(position) position: vec4<f32>) -> @location(0) vec4<f32> {
    let scale = pane.screen.x;
    let at = position.xy / scale;
    let half_size = pane.bounds.zw * 0.5;
    // Round at the bottom only
    let p = at - pane.bounds.xy - half_size;
    let radius = pane.screen.z;
    let q = vec2<f32>(abs(p.x), max(p.y, 0.0)) - half_size + vec2<f32>(radius);
    let depth = radius - length(max(q, vec2<f32>(0.0))) - min(max(q.x, q.y), 0.0);
    let alpha = select(1.0, clamp(depth * scale + 0.5, 0.0, 1.0), radius > 0.0);
    if (alpha <= 0.0) {
        discard;
    }
    var color = player_and_wave(at - pane.shift.xy);
    // Half a step of noise: the soft gradients don't show bands
    let noise = fract(52.9829189 * fract(dot(position.xy, vec2<f32>(0.06711056, 0.00583715)))) - 0.5;
    color += noise / 255.0;
    if (pane.screen.y > 0.5) {
        color = linear(color);
    }
    return vec4<f32>(color * alpha, alpha);
}
