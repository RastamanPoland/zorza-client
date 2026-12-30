# Pośrednik CurseForge

Mały serwer na homelab. Trzyma klucz API CurseForge i dokleja go do zapytań launchera, więc klucza nie ma w `.exe`.

Przepuszcza tylko wyszukiwanie, opisy, listy plików i pobieranie z `forgecdn.net`. Każdy gracz ma limit: 120 zapytań na minutę i 1500 plików na 10 minut.

## 1. Uruchomienie na homelabie

Potrzebny jest Docker z Compose.

```sh
git clone https://github.com/RastamanPoland/zorza-client
cd zorza-client/proxy
nano curseforge_key.txt        # wklej sam klucz, bez cudzysłowów
docker compose up -d --build
curl http://localhost:8787/health
curl "http://localhost:8787/v1/mods/search?classId=6&pageSize=1"
```

Pierwszy `curl` ma wypisać `{"ok":true}`, a drugi dane jednego moda. `curseforge_key.txt` jest w `.gitignore`, więc nie trafi na GitHuba.

## 2. Test w sieci domowej

W launcherze: **Ustawienia → Serwer CurseForge** → `http://ADRES-HOMELABA:8787`. Zwykłe `http://` działa tylko z adresami sieci domowej.

## 3. Dostęp z internetu (Cloudflare Tunnel)

Potrzebna jest domena dodana do Cloudflare. Portu 8787 nie przekierowuj na routerze.

1. W panelu Cloudflare Zero Trust utwórz tunel typu Cloudflared i skopiuj jego token.
2. W folderze `proxy` utwórz plik `.env` z linią `TUNNEL_TOKEN=token`.
3. W tunelu dodaj publiczny adres, np. `cf.twojadomena.pl`, typ **HTTP**, cel `proxy:8787`.
4. `docker compose --profile tunnel up -d`
5. Sprawdź w przeglądarce `https://cf.twojadomena.pl/health`.

Nie włączaj dla tego adresu Cloudflare Access ani wyzwań dla botów, bo launcher ich nie przejdzie.

## 4. Adres wbudowany w launcher

GitHub → repozytorium → **Settings → Secrets and variables → Actions → Variables** → nowa zmienna `CURSEFORGE_PROXY_URL` = `https://cf.twojadomena.pl`. Następne budowanie wbuduje ten adres. Adres jest publiczny, klucz nie.

## Obsługa

```sh
docker compose logs -f proxy                 # podgląd
docker compose restart proxy                 # po zmianie klucza
git pull && docker compose up -d --build     # aktualizacja
node --test                                  # testy (Node 22+)
```
