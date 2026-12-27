package dev.arcdesk.app.gl

/**
 * GLSL ES 3.00 ports of the desktop shaders (`arcdesk/render/gl.py`). The screen shader is the
 * same maths: footprint-adaptive supersampling (crisp text at any size), an optional unsharp mask
 * when the screen is minified, an anti-aliased border, and an optional software cursor. GLES has
 * no rectangle textures, so sources are always 2D textures sampled at pixel / size.
 */
object Shaders {
    const val SCREEN_VS = """#version 300 es
layout(location = 0) in vec3 a_pos;
layout(location = 1) in vec2 a_uv;
uniform mat4 u_mvp;
out vec2 v_uv;
void main() {
    v_uv = a_uv;
    gl_Position = u_mvp * vec4(a_pos, 1.0);
}
"""

    const val SCREEN_FS = """#version 300 es
precision highp float;
in vec2 v_uv;
out vec4 frag;
uniform sampler2D u_tex;
uniform vec2 u_size;           // source size in pixels
uniform float u_opacity;
uniform float u_sharpen;
uniform float u_bright;
uniform int u_has_cursor;
uniform sampler2D u_cursor;
uniform vec4 u_cursor_rect;    // x, y, w, h in source pixels
uniform int u_swap_rb;

vec4 tap(vec2 px) {            // px: position in source pixels
    vec4 c = texture(u_tex, px / u_size);
    if (u_has_cursor == 1) {
        vec2 q = (px - u_cursor_rect.xy) / u_cursor_rect.zw;
        if (q.x >= 0.0 && q.y >= 0.0 && q.x <= 1.0 && q.y <= 1.0) {
            vec4 k = texture(u_cursor, q);
            c.rgb = mix(c.rgb, k.rgb, k.a);
        }
    }
    return c;
}

void main() {
    vec2 p = v_uv * u_size;
    vec2 dx = dFdx(p), dy = dFdy(p);
    float foot = max(length(dx), length(dy));
    int n = int(clamp(ceil(foot), 1.0, 4.0));
    vec4 acc = vec4(0.0);
    if (n == 1) {
        // rotated-grid 4x supersampling
        acc += tap(p + dx * -0.125 + dy * -0.375);
        acc += tap(p + dx *  0.375 + dy * -0.125);
        acc += tap(p + dx *  0.125 + dy *  0.375);
        acc += tap(p + dx * -0.375 + dy *  0.125);
        acc *= 0.25;
    } else {
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                vec2 o = (vec2(i, j) + 0.5) / float(n) - 0.5;
                acc += tap(p + dx * o.x + dy * o.y);
            }
        }
        acc /= float(n * n);
    }
    if (u_sharpen > 0.0) {
        vec4 wide = 0.25 * (tap(p + dx + dy) + tap(p - dx - dy) + tap(p + dx - dy) + tap(p - dx + dy));
        float k = u_sharpen * clamp(foot - 0.6, 0.0, 1.0);
        acc = clamp(acc + k * (acc - wide), 0.0, 1.0);
    }
    if (u_swap_rb == 1) acc = acc.bgra;
    // anti-aliased screen border (about one display pixel wide)
    vec2 fw = fwidth(v_uv);
    float edge = smoothstep(0.0, fw.x * 1.2, v_uv.x) * smoothstep(0.0, fw.x * 1.2, 1.0 - v_uv.x)
               * smoothstep(0.0, fw.y * 1.2, v_uv.y) * smoothstep(0.0, fw.y * 1.2, 1.0 - v_uv.y);
    float a = u_opacity * edge;
    frag = vec4(acc.rgb * u_bright * a, a);
}
"""

    const val FLAT_VS = """#version 300 es
layout(location = 0) in vec2 a_pos;
uniform vec4 u_rect;   // x, y, w, h in NDC
void main() { gl_Position = vec4(u_rect.xy + a_pos * u_rect.zw, 0.0, 1.0); }
"""

    const val FLAT_FS = """#version 300 es
precision mediump float;
out vec4 frag;
uniform vec4 u_color;
void main() { frag = u_color; }
"""
}
