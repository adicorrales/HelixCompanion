#!/bin/sh
# Installs the versioned hooks into this clone's .git/hooks.
# Run it again after a fresh clone:  sh .githooks/install.sh
set -e

cd "$(git rev-parse --show-toplevel)"

hooks_dir=$(git rev-parse --git-path hooks)
mkdir -p "$hooks_dir"

write_hook() {
    hook_name="$1"
    target_script="$2"
    cat > "$hooks_dir/$hook_name" <<HOOK
#!/bin/sh
exec sh "\$(git rev-parse --show-toplevel)/.githooks/$target_script" "\$@"
HOOK
    chmod +x "$hooks_dir/$hook_name" 2>/dev/null || true
    echo "✅ Hook instalado en: $hooks_dir/$hook_name"
}

# pre-commit runs for every commit; post-merge adds the bump commit after a
# merge (Git builds automatic merges before pre-commit can touch their tree).
write_hook pre-commit pre-commit
write_hook post-merge post-merge

chmod +x ".githooks/pre-commit" ".githooks/post-merge" 2>/dev/null || true

echo "   Activa 'Run Git hooks' en Android Studio > Settings > Version Control > Git."
