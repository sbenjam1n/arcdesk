"""Thin OpenGL helpers + shaders (GL 3.3 core / macOS 4.1 core)."""
from __future__ import annotations

import ctypes
import math

import OpenGL

OpenGL.ERROR_CHECKING = False
OpenGL.ERROR_LOGGING = False
from OpenGL import GL  # noqa: E402

import numpy as np  # noqa: E402

SCREEN_VS = """
#version 330 core
layout(location = 0) in vec3 a_pos;
layout(location = 1) in vec2 a_uv;
uniform mat4 u_mvp;
out vec2 v_uv;
void main() {
    v_uv = a_uv;
    gl_Position = u_mvp * vec4(a_pos, 1.0);
}
"""

# Screen shader: footprint-adaptive supersampling (crisp text at any size),
# optional unsharp mask, anti-aliased edges, optional software cursor.
SCREEN_FS = """
#version 330 core
in vec2 v_uv;
out vec4 frag;
uniform sampler2DRect u_texr;
uniform sampler2D u_tex2;
uniform int u_rect;            // 1: rectangle texture (pixel coords)
uniform vec2 u_size;           // source size in pixels
uniform float u_opacity;
uniform float u_sharpen;
uniform float u_bright;
uniform int u_has_cursor;
uniform sampler2D u_cursor;
uniform vec4 u_cursor_rect;    // x, y, w, h in source pixels
uniform int u_swap_rb;

vec4 tap(vec2 px) {            // px: position in source pixels
    vec4 c;
    if (u_rect == 1) c = texture(u_texr, px);
    else c = texture(u_tex2, px / u_size);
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

FLAT_VS = """
#version 330 core
layout(location = 0) in vec2 a_pos;
uniform vec4 u_rect;   // x, y, w, h in NDC
void main() { gl_Position = vec4(u_rect.xy + a_pos * u_rect.zw, 0.0, 1.0); }
"""

FLAT_FS = """
#version 330 core
out vec4 frag;
uniform vec4 u_color;
void main() { frag = u_color; }
"""


def compile_program(vs: str, fs: str) -> int:
    def sh(src, kind):
        s = GL.glCreateShader(kind)
        GL.glShaderSource(s, src)
        GL.glCompileShader(s)
        if not GL.glGetShaderiv(s, GL.GL_COMPILE_STATUS):
            raise RuntimeError(GL.glGetShaderInfoLog(s).decode())
        return s

    v, f = sh(vs, GL.GL_VERTEX_SHADER), sh(fs, GL.GL_FRAGMENT_SHADER)
    p = GL.glCreateProgram()
    GL.glAttachShader(p, v)
    GL.glAttachShader(p, f)
    GL.glLinkProgram(p)
    if not GL.glGetProgramiv(p, GL.GL_LINK_STATUS):
        raise RuntimeError(GL.glGetProgramInfoLog(p).decode())
    GL.glDeleteShader(v)
    GL.glDeleteShader(f)
    return p


class Uniforms:
    def __init__(self, prog: int):
        self.prog = prog
        self._loc = {}

    def __getitem__(self, name: str) -> int:
        if name not in self._loc:
            self._loc[name] = GL.glGetUniformLocation(self.prog, name)
        return self._loc[name]


def screen_mesh(width: float, height: float, curvature: float, distance: float, segments: int = 64):
    """Vertices (x, y, z, u, v) for a screen centred at the origin, facing +z.

    curvature c in [0, 1]: cylinder radius = distance / c (c = 1: centred on the
    viewer, so every column is the same distance away). Arc length is preserved
    so the screen keeps its width.
    """
    c = max(0.0, min(1.0, curvature))
    segs = segments if c > 1e-3 else 1
    verts = []
    radius = distance / c if c > 1e-3 else 0.0
    for i in range(segs + 1):
        u = i / segs
        s = (u - 0.5) * width
        if radius:
            phi = s / radius
            x, z = radius * math.sin(phi), radius * (1 - math.cos(phi))
        else:
            x, z = s, 0.0
        verts.append((x, -height / 2, z, u, 1.0))
        verts.append((x, height / 2, z, u, 0.0))
    return np.array(verts, dtype=np.float32)


class Mesh:
    """Triangle strip VAO."""

    def __init__(self, data: np.ndarray, stride_floats: int, layout):
        self.vao = GL.glGenVertexArrays(1)
        self.vbo = GL.glGenBuffers(1)
        self.stride = stride_floats
        self.count = data.size // stride_floats      # vertices, whether data is (n, stride) or flat
        GL.glBindVertexArray(self.vao)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, self.vbo)
        GL.glBufferData(GL.GL_ARRAY_BUFFER, data.nbytes, data, GL.GL_DYNAMIC_DRAW)
        off = 0
        for loc, n in layout:
            GL.glEnableVertexAttribArray(loc)
            GL.glVertexAttribPointer(loc, n, GL.GL_FLOAT, GL.GL_FALSE, stride_floats * 4, ctypes.c_void_p(off * 4))
            off += n
        GL.glBindVertexArray(0)

    def update(self, data: np.ndarray) -> None:
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, self.vbo)
        self.count = data.size // self.stride
        GL.glBufferData(GL.GL_ARRAY_BUFFER, data.nbytes, data, GL.GL_DYNAMIC_DRAW)

    def draw(self) -> None:
        GL.glBindVertexArray(self.vao)
        GL.glDrawArrays(GL.GL_TRIANGLE_STRIP, 0, self.count)

    def delete(self) -> None:
        GL.glDeleteBuffers(1, [self.vbo])
        GL.glDeleteVertexArrays(1, [self.vao])


def make_texture(target=GL.GL_TEXTURE_2D, filt=GL.GL_LINEAR) -> int:
    t = GL.glGenTextures(1)
    GL.glBindTexture(target, t)
    GL.glTexParameteri(target, GL.GL_TEXTURE_MIN_FILTER, filt)
    GL.glTexParameteri(target, GL.GL_TEXTURE_MAG_FILTER, filt)
    GL.glTexParameteri(target, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
    GL.glTexParameteri(target, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
    return t
