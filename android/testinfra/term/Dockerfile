# Terminal recordings for the VT emulator's conformance tests (execution plan 4.6): real programs run
# in tmux, which records what they write (pipe-pane) and what it shows (capture-pane).
FROM debian:bookworm-slim
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        tmux vim htop vttest less locales procps python3 ncurses-term \
    && sed -i 's/^# *en_US.UTF-8/en_US.UTF-8/' /etc/locale.gen && locale-gen \
    && rm -rf /var/lib/apt/lists/*
ENV LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 TZ=UTC
RUN useradd -m -s /bin/bash term
USER term
WORKDIR /home/term
