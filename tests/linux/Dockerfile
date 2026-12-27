# Headless Linux test bed for ArcDesk: Xvfb + Mesa llvmpipe (OpenGL 4.5).
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
      python3 python3-venv python3-pip python3-gi gir1.2-gstreamer-1.0 \
      xvfb xserver-xorg-core xserver-xorg-video-dummy x11-xserver-utils x11-apps xterm xdotool imagemagick x11vnc \
      libgl1 libglx-mesa0 libgl1-mesa-dri libegl1 \
      libx11-6 libxext6 libxfixes3 libxrandr2 libxinerama1 libxcursor1 libxi6 libxkbcommon0 \
      libhidapi-hidraw0 libhidapi-libusb0 libusb-1.0-0 \
      gstreamer1.0-tools gstreamer1.0-plugins-base \
    && rm -rf /var/lib/apt/lists/*
RUN python3 -m venv --system-site-packages /venv && /venv/bin/pip install --no-cache-dir hidapi glfw PyOpenGL numpy pytest
WORKDIR /src
