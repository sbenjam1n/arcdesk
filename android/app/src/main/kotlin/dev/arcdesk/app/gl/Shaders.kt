package dev.arcdesk.app.gl

/**
 * GLSL ES 3.00 ports of the desktop shaders (`arcdesk/render/gl.py`). The screen shader is the
 * same maths: footprint-adaptive supersampling (crisp text at any size), an optional unsharp mask
 * when the screen is minified, an anti-aliased border, and an optional software cursor. GLES has
 * no rectangle textures, so sources are 2D textures sampled at pixel / size, or external textures
 * (a SurfaceTexture's frames, execution plan 5.3) sampled through the SurfaceTexture's transform.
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

    /** The screen shader for 2D textures, or with [external] for `GL_TEXTURE_EXTERNAL_OES` ones. */
    fun screenFs(external: Boolean): String = SCREEN_FS
        .replace("//EXTENSION", if (external) "#extension GL_OES_EGL_image_external_essl3 : require" else "")
        .replace("//SAMPLER", if (external) "uniform samplerExternalOES u_tex;" else "uniform sampler2D u_tex;")
        .replace(
            "//LOOKUP",
            // the mesh's v runs down from the top; a SurfaceTexture's transform takes GL's t, which runs up
            if (external) "texture(u_tex, (u_texm * vec4(uv.x, 1.0 - uv.y, 0.0, 1.0)).xy)" else "texture(u_tex, uv)",
        )

    private const val SCREEN_FS = """#version 300 es
//EXTENSION
precision highp float;
in vec2 v_uv;
out vec4 frag;
//SAMPLER
uniform mat4 u_texm;           // external textures: the SurfaceTexture's transform
uniform vec2 u_size;           // source size in pixels
uniform float u_opacity;
uniform float u_sharpen;
uniform float u_bright;
uniform int u_has_cursor;
uniform sampler2D u_cursor;
uniform vec4 u_cursor_rect;    // x, y, w, h in source pixels
uniform int u_swap_rb;
uniform int u_tex_alpha;       // the texture's alpha is coverage, its colours premultiplied (a see-through terminal)
uniform int u_focus;           // this screen has input focus: a thin outline just inside its edge

vec4 lookup(vec2 uv) { return //LOOKUP; }

vec4 tap(vec2 px) {            // px: position in source pixels
    vec4 c = lookup(px / u_size);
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
    if (u_focus == 1) {
        // about 2.5 display pixels wide, mixed in over the content (premultiplied, so terminals too)
        vec2 px = min(v_uv, 1.0 - v_uv) / max(fw, vec2(1e-6));
        float ring = 0.7 * (1.0 - smoothstep(2.0, 3.0, min(px.x, px.y)));
        acc = vec4(mix(acc.rgb, vec3(0.35, 0.75, 1.0), ring), mix(u_tex_alpha == 1 ? acc.a : 1.0, 1.0, ring));
    }
    float edge = smoothstep(0.0, fw.x * 1.2, v_uv.x) * smoothstep(0.0, fw.x * 1.2, 1.0 - v_uv.x)
               * smoothstep(0.0, fw.y * 1.2, v_uv.y) * smoothstep(0.0, fw.y * 1.2, 1.0 - v_uv.y);
    float a = u_opacity * edge;
    frag = vec4(acc.rgb * u_bright * a, (u_tex_alpha == 1 ? acc.a : 1.0) * a);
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
