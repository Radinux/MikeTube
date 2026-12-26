// The app's visual effects, all in one shader (the Android app's LiquidGlass, LiquidWave and CoverLights).
// iced can't give a shader what's drawn behind it. But behind the glass there are only the backdrops drawn here: the
// glass works out the backdrop again, at the place its edge bends the light to.
//
// Colors are mixed as sRGB values (like Android), places are in logical pixels.

struct Pane {
    // The window's scale, 1 when the screen wants linear colors, what to draw, how much light
    screen: vec4<f32>,
    // Where this pane is (x, y, width, height), and the part of the window the backdrops fill
    bounds: vec4<f32>,
    body: vec4<f32>,
    // How far an animation moves the pane from its place; its corners' radius; 1: round only at the bottom
    shift: vec4<f32>,
    // The glass: the width of its bent edge, how much it bends, -, -
    glass: vec4<f32>,
    tint: vec4<f32>,
    // The cover's color, and the same one bright (the wave)
    cover: vec4<f32>,
    bright: vec4<f32>,
    // Where the cover is
    art: vec4<f32>,
    // Bass, the last hit, -, -
    beat: vec4<f32>,
    // The pointer, and 1 when it's over the pane
    pointer: vec4<f32>,
    // The wave's heights (40, from 0 to 1), and the cover in 8 x 8 colors
    crest: array<vec4<f32>, 10>,
    grid: array<vec4<f32>, 64>,
}

@group(0) @binding(0) var<uniform> pane: Pane;

const NIGHT = vec3<f32>(0.0784, 0.0706, 0.0627);
const EMBER = vec3<f32>(0.2275, 0.1412, 0.0941);
const ASH = vec3<f32>(0.149, 0.1412, 0.1373);
const GINGER = vec3<f32>(0.878, 0.478, 0.18);
const APRICOT = vec3<f32>(0.961, 0.647, 0.392);

@vertex
fn vertex(@builtin(vertex_index) i: u32) -> @builtin(position) vec4<f32> {
    let corner = vec2<f32>(f32((i << 1u) & 2u), f32(i & 2u));
    return vec4<f32>(corner * 2.0 - 1.0, 0.0, 1.0);
}

// How far inside a rounded rectangle `p` (from its middle) is, and the way out from there.
fn inside(p: vec2<f32>, half_size: vec2<f32>, radius: f32) -> vec3<f32> {
    let q = abs(p) - half_size + vec2<f32>(radius);
    let depth = radius - length(max(q, vec2<f32>(0.0))) - min(max(q.x, q.y), 0.0);
    var n = vec2<f32>(0.0, 1.0);
    if (q.x > 0.0 && q.y > 0.0) {
        n = normalize(q);
    } else if (q.x > q.y) {
        n = vec2<f32>(1.0, 0.0);
    }
    let way = select(vec2<f32>(-1.0), vec2<f32>(1.0), p >= vec2<f32>(0.0));
    return vec3<f32>(depth, n * way);
}

// ---------------------------------------------------------------- the pages' backdrop

// A patch of light, soft at its edge.
fn patch_at(p: vec2<f32>, center: vec2<f32>, size: vec2<f32>) -> f32 {
    return 1.0 - smoothstep(0.3, 1.0, length((p - center) / size));
}

// The warm night, with patches of light like a calico's fur.
fn backdrop(p: vec2<f32>) -> vec3<f32> {
    let size = pane.body.zw;
    let c = p - pane.body.xy;
    let way = vec2<f32>(0.6755, 0.7374);
    let t = clamp(dot(c - size * 0.5, way) / dot(size, way) + 0.5, 0.0, 1.0);
    var color = mix(EMBER, NIGHT, smoothstep(0.0, 0.55, t));
    color = mix(color, ASH, smoothstep(0.55, 1.0, t));
    color = mix(color, NIGHT, 0.35);
    let u = c / size;
    let round = vec2<f32>(size.y / size.x, 1.0);
    color = mix(color, GINGER, 0.26 * patch_at(u, vec2<f32>(0.10, 0.04), round * 0.42));
    color = mix(color, APRICOT, 0.12 * patch_at(u, vec2<f32>(0.72, -0.06), round * 0.50));
    color = mix(color, GINGER, 0.17 * patch_at(u, vec2<f32>(0.97, 0.72), round * 0.46));
    color = mix(color, APRICOT, 0.13 * patch_at(u, vec2<f32>(0.16, 1.02), round * 0.38));
    color = mix(color, GINGER, 0.10 * patch_at(u, vec2<f32>(0.55, 1.06), round * 0.30));
    return color;
}

// ---------------------------------------------------------------- the open player's backdrop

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

// ---------------------------------------------------------------- the glass

fn behind(p: vec2<f32>, open_player: bool) -> vec3<f32> {
    if (open_player) {
        return player_and_wave(p);
    }
    return backdrop(p);
}

// The backdrop seen through the pane: bent near its edge, tinted, with light caught by the edge.
fn liquid(at: vec2<f32>, p: vec2<f32>, shape: vec3<f32>, open_player: bool) -> vec3<f32> {
    let depth = shape.x;
    let n = shape.yz;
    let s = 1.0 - clamp(depth / pane.glass.x, 0.0, 1.0);
    let bend = s * s;
    var color = behind(p - n * bend * pane.glass.y * 1.5, open_player);
    color = mix(color, pane.tint.rgb, pane.tint.a);
    // The curved edge catches the light from above, and a little on the other side
    let facing = dot(n, normalize(vec2<f32>(-0.45, -0.9)));
    let caught = max(facing, 0.0) + 0.35 * max(-facing, 0.0);
    color += vec3<f32>(1.0) * bend * s * caught * 0.13;
    let line = 1.0 - smoothstep(0.6, 1.6, depth);
    var edge = 0.10 + 0.42 * caught;
    // The pointer is a lamp: a faint light under it, a bright one on the edge near it
    if (pane.pointer.z > 0.0) {
        let away = at - pane.pointer.xy;
        let near = exp(-dot(away, away) / 22500.0);
        color += APRICOT * near * 0.055;
        edge += near * 0.5;
    }
    return mix(color, vec3<f32>(1.0, 0.98, 0.95), clamp(line * edge, 0.0, 1.0));
}

fn linear(c: vec3<f32>) -> vec3<f32> {
    let v = clamp(c, vec3<f32>(0.0), vec3<f32>(1.0));
    return select(pow((v + 0.055) / 1.055, vec3<f32>(2.4)), v / 12.92, v <= vec3<f32>(0.04045));
}

@fragment
fn fragment(@builtin(position) position: vec4<f32>) -> @location(0) vec4<f32> {
    let scale = pane.screen.x;
    let at = position.xy / scale;
    let kind = i32(pane.screen.z);
    let half_size = pane.bounds.zw * 0.5;
    var p = at - pane.bounds.xy - half_size;
    if (pane.shift.w > 0.5 && p.y < 0.0) {
        // Square at the top
        p = vec2<f32>(p.x, 0.0);
    }
    let shape = inside(p, half_size, min(pane.shift.z, min(half_size.x, half_size.y)));
    var alpha = clamp(shape.x * scale + 0.5, 0.0, 1.0);
    if (pane.shift.z <= 0.0) {
        alpha = 1.0;
    }
    if (alpha <= 0.0) {
        discard;
    }
    let still = at - pane.shift.xy;
    var color: vec3<f32>;
    switch kind {
        case 0: { color = backdrop(at); }
        case 1: { color = liquid(at, at, shape, false); }
        case 2: { color = player_and_wave(still); }
        default: { color = liquid(at, still, shape, true); }
    }
    // Half a step of noise: the soft gradients don't show bands
    let noise = fract(52.9829189 * fract(dot(position.xy, vec2<f32>(0.06711056, 0.00583715)))) - 0.5;
    color += noise / 255.0;
    if (pane.screen.y > 0.5) {
        color = linear(color);
    }
    return vec4<f32>(color * alpha, alpha);
}
