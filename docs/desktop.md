# Use the phone from desktop T3 Code

The phone runs T3 and Codex. Both T3 clients use the same projects, threads, files and permissions. This setup uses Cortex on Android and a Linux desktop with systemd. Both machines need Python 3.11 or newer with TLS 1.3 and the OpenSSL 3 command line for initial setup.

## Daily use

1. On the phone, start the usual server in Cortex if it isn't already running.

   ```sh
   python3 ~/cortex-runtime.py --direct-tools --hosted-search
   ```

2. In a separate Cortex tab, start sharing. Replace the example address with the phone's current Wi-Fi IPv4 address. Leave both tabs running.

   ```sh
   python3 ~/cortex-desktop.py serve 192.168.1.10
   ```

3. Open **Settings → Environments** on desktop T3. The phone may be named **localhost**. Identify it by its route `http://127.0.0.1:39844`. Open a project on that environment. In its terminal, run `uname -m` to confirm `aarch64` on this phone. Renaming the environment in T3 changes its name on all clients.

Stop sharing with **Ctrl+C** in the second tab. The first tab keeps serving the phone's local client. After a phone restart, repeat steps 1 and 2. Wireless debugging can stay off.

## What connects where

| Location | Listener | Purpose |
| --- | --- | --- |
| Desktop | `127.0.0.1:39844` | Local route used by desktop T3. A user socket starts the bridge on demand. |
| Wi-Fi | Phone's private IPv4 address on port `39844` | TLS 1.3 with a certificate required on both ends. Each end trusts only its paired peer. |
| Phone | `127.0.0.1:39843` | Existing T3 server and mobile route. T3 still requires its own client pairing. |

The HTTP and WebSocket traffic stays inside the encrypted connection across Wi-Fi. Other processes on the desktop can reach its loopback listener. Treat the desktop account and the Cortex runtime as trusted, especially when Codex has Full access. Keep the keys in private storage. Leave T3's LAN sharing off.

## One-time setup for a new pair

Skip this section on an already configured pair. Start with the [working Cortex runtime](cortex-feasibility.md#reopening-the-test-on-this-phone).

1. Copy [cortex-desktop.py](../scripts/cortex-desktop.py) to `~/cortex-desktop.py` in Cortex. Run `python3 ~/cortex-desktop.py init phone` there. On the desktop, from the Shellcase checkout, run `python3 scripts/cortex-desktop.py init desktop`. Each command creates a new private `~/.shellcase-desktop` directory and refuses to replace an existing one.
2. Exchange **only** the two public `self.crt` files through a trusted channel. Save the other device's certificate as `~/.shellcase-desktop/peer.crt` on each side. Compare `sha256sum ~/.shellcase-desktop/self.crt` with `sha256sum ~/.shellcase-desktop/peer.crt` on the other side in both directions. Never transfer `self.key`.
3. Install the desktop service from the repository root, substituting the same Wi-Fi address you use on the phone.

   ```sh
   install -m 700 scripts/cortex-desktop.py ~/.shellcase-desktop/
   printf 'PHONE_IP=192.168.1.10\n' > ~/.shellcase-desktop/phone.conf
   install -D -m 644 -t ~/.config/systemd/user/ scripts/shellcase-phone.socket scripts/shellcase-phone.service
   systemctl --user daemon-reload
   systemctl --user enable --now shellcase-phone.socket
   ```

4. Start both phone tabs as described above. Check the route from the desktop.

   ```sh
   curl --noproxy '*' -fsS --max-time 12 http://127.0.0.1:39844/.well-known/t3/environment
   ```

   Compare the returned environment ID with the result of the same command in Cortex using port `39843`. This checks the route before granting a desktop session.
5. For [T3 pairing](https://github.com/pingdotgg/t3code/blob/v0.1.16/docs/user/remote-access.md#pair-over-a-lan-or-private-network), run the following in a spare Cortex tab. This uses the same profile as the running phone server.

   ```sh
   bash ~/shellcase sh -c 't3 auth pairing create --base-dir "$T3CODE_HOME" --ttl 5m --label "Shellcase desktop" --base-url http://127.0.0.1:39844'
   ```

   On desktop, select **Settings → Environments → Add environment → Remote link**. Enter `http://127.0.0.1:39844` as the host and enter the one-time pairing code directly in T3. Keep the code and link private. If T3 already opened a confirmation for that exact address from a pairing link, confirm it once and skip manual entry.

## Recovery and removal

- **Address changed** — Stop sharing on the phone, update `PHONE_IP` in `~/.shellcase-desktop/phone.conf` on the desktop, restart sharing at the new address, then run `systemctl --user restart shellcase-phone.service`. The desktop T3 route stays the same.
- **Connection failed** — Check that both devices can reach each other on the private network, both Cortex tabs are running and the addresses match. Check `systemctl --user status shellcase-phone.socket shellcase-phone.service` and `journalctl --user -u shellcase-phone.service -n 20`. If the route works but T3 requests a new session, repeat just the pairing step.
- **Certificate renewal** — Certificates last 365 days. Inspect them with `openssl x509 -in ~/.shellcase-desktop/self.crt -noout -dates`. To rotate keys, stop sharing and the desktop units, move both private directories aside securely, and repeat setup with new keys. Revoke a lost device's T3 session separately.
- **Remove access** — Stop the phone bridge. In the phone server's **Sharing & access** settings, revoke the desktop session. On desktop, remove the phone from **Environments** and run `systemctl --user disable --now shellcase-phone.socket` followed by `systemctl --user stop shellcase-phone.service`. To retire that desktop certificate, remove its `peer.crt` from the phone's private bridge directory before sharing again.

Run `python3 -B -m unittest discover -s tests -v` from the repository root to test the bridge with disposable identities and a local echo server.
