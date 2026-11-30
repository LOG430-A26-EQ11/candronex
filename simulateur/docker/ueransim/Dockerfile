FROM ubuntu:24.04

RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
        ca-certificates \
        cmake \
        g++ \
        git \
        iproute2 \
        libsctp-dev \
        lksctp-tools \
        make \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /opt/UERANSIM
RUN git clone --depth 1 https://github.com/aligungr/UERANSIM . \
    && make -j"$(nproc)" \
    && mkdir -p /opt/UERANSIM/config

CMD ["sleep", "infinity"]
