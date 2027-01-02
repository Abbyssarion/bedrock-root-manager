package com.abbyssarion.bedrockrootmanager.core

/**
 * Constantes fijas y estrictas para el entorno chroot y el servidor Bedrock.
 * Las rutas del contenedor están hardcodeadas por seguridad y nunca deben ser dinámicas.
 */
object ChrootConstants {
    // Ruta absoluta fija del contenedor Debian ARM64
    const val CHROOT_DIR = "/data/local/debian_bedrock"

    // Subrutas estrictas de montaje permitidas (NUNCA incluir /sdcard, /storage ni particiones Android)
    const val MOUNT_PROC = "$CHROOT_DIR/proc"
    const val MOUNT_SYS = "$CHROOT_DIR/sys"
    const val MOUNT_DEV = "$CHROOT_DIR/dev"
    const val MOUNT_DEV_PTS = "$CHROOT_DIR/dev/pts"

    val ALLOWED_MOUNT_TARGETS: Set<String> = setOf(
        MOUNT_PROC,
        MOUNT_SYS,
        MOUNT_DEV,
        MOUNT_DEV_PTS
    )

    val FORBIDDEN_MOUNT_PREFIXES: List<String> = listOf(
        "/sdcard",
        "/storage",
        "/mnt/runtime",
        "/mnt/user",
        "/system",
        "/vendor",
        "/product",
        "/odm",
        "/apex"
    )

    // Rutas internas (relativas al chroot) y de host (absolutas en Android)
    const val CHROOT_SERVER_DIR = "/opt/bedrock"
    const val HOST_SERVER_DIR = "$CHROOT_DIR$CHROOT_SERVER_DIR"
    const val HOST_SERVER_BINARY = "$HOST_SERVER_DIR/bedrock_server"
    const val HOST_SERVER_PROPERTIES = "$HOST_SERVER_DIR/server.properties"

    const val CHROOT_PLAYIT_BIN = "/usr/local/bin/playit"
    const val HOST_PLAYIT_BIN = "$CHROOT_DIR$CHROOT_PLAYIT_BIN"
    const val CHROOT_PLAYIT_SECRET_DIR = "/root/.config/playit_gg"
    const val CHROOT_PLAYIT_SECRET_PATH = "$CHROOT_PLAYIT_SECRET_DIR/playit.toml"

    const val CHROOT_ZEROTIER_DAEMON = "/usr/sbin/zerotier-one"
    const val HOST_ZEROTIER_DAEMON = "$CHROOT_DIR$CHROOT_ZEROTIER_DAEMON"
    const val ZEROTIER_INSTALL_SCRIPT_URL = "https://install.zerotier.com"

    // Entorno PATH explícito para todas las ejecuciones dentro del chroot Debian
    const val CHROOT_PATH_ENV = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    // Carpeta de respaldos en almacenamiento externo (usada SOLO desde fuera del chroot)
    const val HOST_BACKUP_DIR = "/sdcard/Download/BedrockBackups"

    // Sesiones y socket dedicado de tmux dentro del chroot
    const val TMUX_SOCKET = "/tmp/tmux-bedrock.sock"
    const val TMUX_BEDROCK_SESSION = "bedrock"
    const val TMUX_PLAYIT_SESSION = "playit"

    // Requisito mínimo de espacio libre en /data (1.5 GB)
    const val MIN_FREE_SPACE_BYTES: Long = 1536L * 1024L * 1024L

    // URLs oficiales de descarga
    const val DEBIAN_BOOKWORM_ARM64_PRIMARY_URL =
        "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/dist-arm64v8/bookworm/slim/oci/blobs/rootfs.tar.gz"
    const val DEBIAN_BOOKWORM_ARM64_FALLBACK_URL =
        "https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/dist-arm64v8/bookworm/oci/blobs/rootfs.tar.gz"

    const val BOX64_GPG_KEY_URL =
        "https://pi-apps-coders.github.io/box64-debs/KEY.gpg"
    const val BOX64_REPO_URI =
        "https://Pi-Apps-Coders.github.io/box64-debs/debian"

    // Binario standalone oficial v0.15.26 sin dependencia de systemd/playitd
    const val PLAYIT_STANDALONE_URL =
        "https://github.com/playit-cloud/playit-agent/releases/download/v0.15.26/playit-linux-aarch64"

    const val MINECRAFT_DOWNLOAD_LINKS_API =
        "https://net-secondary.web.minecraft-services.net/api/v1.0/download/links"
    const val MINECRAFT_DOWNLOAD_PAGE_URL =
        "https://www.minecraft.net/en-us/download/server/bedrock"

    // Cabeceras anti-bloqueo 403 simulando navegador real para Microsoft/Mojang
    const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    const val BROWSER_ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,application/json,image/avif,image/webp,*/*;q=0.8"
    const val BROWSER_ACCEPT_LANGUAGE =
        "es-MX,es;q=0.9,en-US;q=0.8,en;q=0.7"
}
