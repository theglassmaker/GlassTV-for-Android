package com.glasstv.launcher.gl

/*
 * Everything GlassTV draws, as the graphics chip is told it. A TV's chip is a
 * small one, so each of these does one thing and no more: a word is a word, a
 * picture is a picture, and only the glass itself does the sums glass needs.
 *
 * All of it is in dp, on a screen 960 by 540, with 0, 0 at the top left.
 */
internal object Shaders {

    /** A rectangle. [part] is what part of its picture it shows, [view] the size of what's drawn on and which way up that is. */
    const val VERTEX = """#version 300 es
in vec2 a; uniform vec4 rect, part; uniform vec3 view; uniform float spin; out highp vec2 p, uv;
void main() {
    uv = part.xy + a * part.zw; p = rect.xy + a * rect.zw;
    if (spin != 0.) { vec2 m = rect.xy + rect.zw * .5, d = p - m; float s = sin(spin), k = cos(spin); p = m + vec2(d.x * k - d.y * s, d.x * s + d.y * k); }
    vec2 c = p * view.xy - 1.; gl_Position = vec4(c.x, c.y * view.z, 0., 1.);
}"""

    private const val SMALL = "#version 300 es\nprecision mediump float; in highp vec2 p, uv; out vec4 o;\n"
    private const val EXACT = "#version 300 es\nprecision highp float; in vec2 p, uv; out vec4 o;\n"

    /** How far outside a rounded box a place is, and Material's seven-sided cookie: arcs of one circle bulging out and of another curving in. */
    private const val SHAPES = """
float sdBox(vec2 q0, vec2 b, float r) { vec2 q = abs(q0) - b + r; return length(max(q, 0.)) + min(max(q.x, q.y), 0.) - r; }
vec3 boxed(vec2 q, vec2 b, float r) {
    vec2 w = abs(q) - b + r, s = vec2(q.x < 0. ? -1. : 1., q.y < 0. ? -1. : 1.), m = max(w, 0.); float l = length(m), n = max(w.x, w.y);
    return n > 0. ? vec3(l - r, s * m / max(l, .0001)) : vec3(n - r, w.x > w.y ? vec2(s.x, 0.) : vec2(0., s.y));
}
float sdCookie(vec2 q0, float big, float turn) {
    vec2 q = q0 / big; float lobe = .8975979, a = atan(q.y, q.x) + 1.5707963 + turn; a = abs(a - lobe * floor(a / lobe + .5)); float r = length(q);
    vec2 v = vec2(r * cos(a), r * sin(a)), c0 = vec2(.60223, 0.), c1 = vec2(1.16583, .56139), e = c1 - c0, w = v - c0;
    return (e.x * w.y - e.y * w.x > 0. ? .39777 - length(v - c1) : length(w) - .39777) * big;
}"""

    /** How much lighter a piece is at its edge: a light from up and to the left by day, a faint one all round at night. */
    private const val LIGHT = """
const vec2 SUN = vec2(-.419, -.908);
float pieceLight(float deep, float small, float seen, float body, float from, float night) {
    float glow = clamp(1. - deep / (clamp(small * .42, 3.5, 9.5) * 1.7), 0., 1.), dark = mix(.58, 1., seen) * .19 * glow * glow * glow;
    float pale = smoothstep(.25, .80, seen), reach = clamp(small * .62, 5., 14.);
    float lit = pow(clamp(1. - deep / reach, 0., 1.), 1.8) * (smoothstep(-.15, 1., from) + .38 * smoothstep(-.15, 1., -from));
    lit *= mix(1., smoothstep(-.35, 1.2, deep), pale);
    float day = mix(.5, 1., body) * (mix(.20, .56, pale) * lit + mix(.14, 1., pale) * .08 * smoothstep(0., reach, deep));
    return mix(day, dark, night);
}"""

    /** A picture, as it is. */
    const val PICTURE = SMALL + "uniform sampler2D tex; uniform float alpha; void main() { o = texture(tex, uv) * alpha; }"

    /** A word or a glyph: only its shape is kept, and it's written in any [ink]. */
    const val WORD = SMALL + "uniform sampler2D tex; uniform vec4 ink; void main() { o = ink * texture(tex, uv).a; }"

    /** Over the whole screen, and nothing seen through it. The least of a grain keeps a slow fade from showing steps. */
    const val COPY = SMALL + """uniform sampler2D tex; uniform float shade;
void main() { highp float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(.06711056, .00583715)))) - .5; o = vec4(texture(tex, uv).rgb * shade + n / 255., 1.); }"""

    /** A picture with round corners, or a cookie's. [clip]: where a row fades out at its ends. */
    const val TILE = EXACT + SHAPES + """
uniform sampler2D tex; uniform vec4 box, shape, clip; uniform float px, bias;
void main() {
    vec2 q = p - box.xy; float d = sdBox(q, box.zw, shape.x); if (shape.y > 0.) d = mix(d, sdCookie(q, box.z, shape.z), shape.y);
    float k = shape.w * clamp(.5 - d * px, 0., 1.);
    if (clip.z > 0.) k *= smoothstep(clip.x, clip.x + clip.z, p.x) * (1. - smoothstep(clip.y - clip.z, clip.y, p.x));
    o = texture(tex, uv, bias) * k;
}"""

    /** The page: one color going to another on the way down, and big shapes in a third. */
    const val GROUND = EXACT + SHAPES + """
uniform vec3 wash, ground, spot; uniform float turn, much, px;
void main() {
    float y = clamp(p.y / 400., 0., 1.); vec3 c = mix(wash, ground, y * y * (3. - 2. * y));
    if (much > 0.) {
        float e = min(sdCookie(p - vec2(-14., 474.), 178., turn), sdCookie(p - vec2(932., 500.), 132., .3 - turn * 1.3));
        c = mix(c, spot, clamp(.5 - e * px, 0., 1.) * much);
        // Up where a show's picture would be, a big one, a little deeper in the page's own color.
        float big = sdCookie(p - vec2(800., 62.), 214., .5 + turn * .7); c = mix(c, mix(wash, spot, -.62), clamp(.5 - big * px, 0., 1.) * much);
    }
    o = vec4(c, 1.);
}"""

    /** A show's picture, melting into the page at its left and its foot. */
    const val MELT = EXACT + """
uniform sampler2D tex; uniform vec4 rect; uniform float alpha;
void main() {
    vec2 q = (p - rect.xy) / rect.zw; float x = clamp(q.x / .50, 0., 1.), y = clamp((q.y - .46) / .52, 0., 1.), m = x * x * (3. - 2. * x);
    m *= m * .45 + .55; m *= 1. - y * y * (3. - 2. * y); m *= alpha; o = vec4(texture(tex, uv).rgb * m, m);
}"""

    /** Three colors from top to bottom. */
    const val RAMP = EXACT + "uniform vec3 c0, c1, c2; void main() { o = vec4(uv.y < .5 ? mix(c0, c1, uv.y * 2.) : mix(c1, c2, uv.y * 2. - 1.), 1.); }"

    const val VEIL = SMALL + "uniform vec4 fill; void main() { o = fill; }"

    /** The least of a glow round what the remote is on. */
    const val GLOW = EXACT + SHAPES + """
uniform vec4 box, fill; uniform float rad, reach, full;
void main() { float d = sdBox(p - box.xy, box.zw, rad), k = max(d, 0.) / reach, g = exp(-k * k * 2.2) * max(clamp(d + 1., 0., 1.), full); o = fill * g; }"""

    /** Four of a bigger picture's places at once, on the way to a small one. */
    const val SHRINK = SMALL + """uniform sampler2D tex; uniform highp vec2 way;
void main() { o = (texture(tex, uv - way) + texture(tex, uv + way) + texture(tex, uv + vec2(-way.x, way.y)) + texture(tex, uv + vec2(way.x, -way.y))) * .25; }"""

    /** Blurred, one way at a time. Two places are read with each look, by looking between them. */
    const val BLUR = EXACT + """
uniform sampler2D tex; uniform vec2 way; uniform float sigma;
void main() {
    vec4 s = texture(tex, uv); float t = 1.;
    for (int i = 1; i < 26; i += 2) {
        float x = float(i); if (x > sigma * 2.7 + 1.) break;
        float a = exp(-x * x / (2. * sigma * sigma)), b = exp(-(x + 1.) * (x + 1.) / (2. * sigma * sigma)), w = a + b, at = x + b / max(w, .000001);
        s += (texture(tex, uv + way * at) + texture(tex, uv - way * at)) * w; t += 2. * w;
    }
    o = s / t;
}"""

    /** A flat piece of the page: a pill, a card, a button. */
    const val PIECE = EXACT + SHAPES + LIGHT + """
uniform vec4 box, fill, how; uniform float px, night;
void main() {
    vec2 q = p - box.xy; vec3 e = boxed(q, box.zw, how.x); float d = e.x; if (d > 14.) discard;
    float cov = clamp(.5 - d * px, 0., 1.), sh = 0., li = 0.;
    if (cov < .999 && how.z > 0.) { float under = sdBox(q - vec2(0., mix(.6, 1.6, night)), box.zw, how.x); sh = how.z * mix(.7, 1., night) * exp(-max(under, 0.) / mix(2.6, 4.2, night)) * (1. - cov) * clamp((14. - d) / 6., 0., 1.); }
    if (how.y > 0. && (night < .5 || d > -17.)) { float own = dot(fill.rgb, vec3(.213, .715, .072)); li = how.y * pieceLight(max(-d, 0.), min(box.z, box.w), clamp(mix(1. - own, own, fill.a), 0., 1.), fill.a, dot(e.yz, SUN), night); }
    vec3 c = fill.rgb * fill.a * (1. - li) + li; float a = fill.a * (1. - li) + li;
    o = vec4(c * cov + fill.rgb * .22 * sh, a * cov + sh) * how.w;
}"""

    /**
     * What the glass does with what's behind it: [c] is that, already blurred and
     * bent. It's colored, and kept light or dark enough for what's written on it.
     */
    private const val COLOR = """
const vec3 WEIGH = vec3(.213, .715, .072);
vec3 colored(vec3 c, vec4 k, vec2 lim, out float busy, vec3 ground) {
    vec3 apart = abs(c - ground); busy = clamp(max(apart.r, max(apart.g, apart.b)) * 3. - .12, 0., 1.);
    c = clamp(mix(vec3(dot(c, WEIGH)), c, 1.25), 0., 1.); c = mix(c, k.rgb, k.a);
    float s = dot(c, WEIGH), kl = dot(k.rgb, WEIGH), least = kl * k.a, most = least + 1. - k.a, lo = max(least, lim.x), hi = max(min(most, lim.y), lo);
    float to = lo + clamp((s - least) / max(most - least, .001), 0., 1.) * (hi - lo);
    if (to < s) c = c * (to / max(s, .001)); else c = 1. - (1. - c) * ((1. - to) / max(1. - s, .001));
    vec3 own = to < kl ? k.rgb * (to / max(kl, .001)) : 1. - (1. - k.rgb) * ((1. - to) / max(1. - kl, .001));
    return mix(c, own, .84 * k.a);
}
float slopeAt(float d, float bevel) { float t = clamp(-d / bevel, 0., 1.); return 1. - sqrt(max(1. - (1. - t) * (1. - t), 0.)); }"""

    /** One sheet of glass. Its middle is one look at what's behind it; only the edge bends, and splits the light a little. */
    const val GLASS = EXACT + SHAPES + LIGHT + COLOR + """
uniform sampler2D sharp, soft; uniform vec4 box, tint; uniform vec3 body, edge, ground; uniform vec2 keep, per; uniform float rad, px, alpha;
vec3 page(vec2 q) { vec2 t = clamp(q * per, .001, .999); return body.z > 0. ? texture(sharp, t).rgb : texture(soft, t).rgb; }
void main() {
    vec2 q = p - box.xy; vec3 e = boxed(q, box.zw, rad); float d = e.x; vec2 n = e.yz; if (d > 16.) discard;
    float cov = clamp(.5 - d * px, 0., 1.), sh = 0.; if (cov < .999) sh = edge.z * exp(-max(sdBox(q - vec2(0., 1.5), box.zw, rad), 0.) / 5.) * (1. - cov) * clamp((16. - d) / 6., 0., 1.);
    if (cov < .004) { o = vec4(0., 0., 0., sh) * alpha; return; }
    vec3 c; float slope = slopeAt(d, body.x);
    if (slope * body.y > .05) { vec2 off = n * (-slope * body.y); c = vec3(page(p + off * .84).r, page(p + off).g, page(p + off * 1.16).b); } else c = page(p);
    float busy; c = colored(c, tint, keep, busy, ground);
    if (d > -9. || edge.y > 0.) {
        float kl = dot(tint.rgb, WEIGH); vec2 at = clamp(q / box.zw, -1., 1.);
        float along = clamp(.5 + .62 * (at.x * n.y + at.y * n.x), 0., 1.), lit = along * along * (3. - 2. * along), power = edge.x * mix(.55, 1., kl) * mix(.62, 1., busy);
        float glow = clamp(1. + d / 8., 0., 1.), hair = clamp(1. - abs(d + .75) / .95, 0., 1.);
        c += (1. - c) * clamp(power * lit * (glow * glow * glow * .24 + hair * .62), 0., 1.);
        if (edge.y > 0.) c += (1. - c) * (edge.y * pieceLight(max(-d, 0.), min(box.z, box.w), kl, 1., dot(n, SUN), step(.5, 1. - kl)));
    }
    o = vec4(c * cov, cov + sh) * alpha;
}"""

    /** How many can run into each other at once. */
    const val MOST = 9
    /** The same again for each of them. Written out one by one, which is easier on a small chip than looking them up by number. */
    private fun each(does: String) = (0 until MOST).joinToString("\n    ") { "if (count > $it) { " + does.replace("[i]", "[$it]") + " }" }

    /** Several that run into each other like drops, while they do. */
    val DROPS = EXACT + SHAPES + LIGHT + COLOR + """
uniform sampler2D sharp, soft; uniform vec4 box[$MOST], tint[$MOST], keep[$MOST]; uniform vec3 body, edge, ground; uniform vec2 per; uniform float px, alpha; uniform int count;
vec3 page(vec2 q) { vec2 t = clamp(q * per, .001, .999); return body.z > 0. ? texture(sharp, t).rgb : texture(soft, t).rgb; }
void main() {
    float d = 1e4; vec2 g = vec2(0.);
    ${each("vec3 e = boxed(p - box[i].xy, box[i].zw, keep[i].w); float m = keep[i].z + .01, h = max(m - abs(d - e.x), 0.) / m; g = e.x < d ? mix(e.yz, g, h * .5) : mix(g, e.yz, h * .5); d = min(d, e.x) - h * h * m * .25;")}
    if (d > 16.) discard; float cov = clamp(.5 - d * px, 0., 1.), sh = 0.; if (cov < .999) sh = edge.z * exp(-max(d - .9 * g.y, 0.) / 5.) * (1. - cov) * clamp((16. - d) / 6., 0., 1.);
    if (cov < .004) { o = vec4(0., 0., 0., sh) * alpha; return; }
    vec2 n = g / max(length(g), .0001); float slope = slopeAt(d, body.x); vec3 c;
    if (slope * body.y > .05) { vec2 off = n * (-slope * body.y); c = vec3(page(p + off * .84).r, page(p + off).g, page(p + off * 1.16).b); } else c = page(p);
    vec4 sum = vec4(0.); vec2 lim = vec2(0.); float all = 0., size = 0.;
    ${each("float e = sdBox(p - box[i].xy, box[i].zw, keep[i].w), w = exp(-max(e - d, 0.) / (2.6 + keep[i].z * .16)) * (1. + 7. * (1. - smoothstep(-7., 5., e))); sum += tint[i] * w; lim += keep[i].xy * w; all += w; size += min(box[i].z, box[i].w) * w;")}
    float busy; vec4 k = sum / max(all, .0001); c = colored(c, k, lim / max(all, .0001), busy, ground); float kl = dot(k.rgb, WEIGH);
    c += (1. - c) * (edge.y * pieceLight(max(-d, 0.), size / max(all, .0001), kl, 1., dot(n, SUN), step(.5, 1. - kl))); o = vec4(c * cov, cov + sh) * alpha;
}"""

    /** Everything that falls, in one go: where it is, how long and wide, how strong, and how far it leans. */
    const val FALL_V = """#version 300 es
in vec2 a; in vec4 q, r; uniform vec3 view; uniform float unit; out vec2 uv; out float strong, round_;
void main() { uv = a; strong = r.x; round_ = r.z; vec2 at = r.z > .5 ? q.xy + (a - .5) * 2. * q.w : q.xy + vec2((a.x - .5) * 2. * q.w - r.y * q.z * a.y, q.z * a.y), c = at * unit * view.xy - 1.; gl_Position = vec4(c.x, c.y * view.z, 0., 1.); }"""
    const val FALL_F = """#version 300 es
precision mediump float; in vec2 uv; in float strong, round_; uniform vec4 top, foot; out vec4 o;
void main() { vec4 c = mix(top, foot, uv.y); float k = round_ > .5 ? 1. - smoothstep(.35, 1., length(uv * 2. - 1.)) : smoothstep(0., .5, .62 - abs(uv.x - .5)), s = strong * c.a * k; o = vec4(c.rgb * s, s); }"""
}
