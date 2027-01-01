# Quadra

Live charts for crypto, forex, commodities and shares, on your phone or in a browser.

- 54 indicators and 83 drawing tools
- Price and trend-line alerts, bar replay, and up to four linked charts
- A momentum strategy, a separate trend rule for gold, buy zones and stop losses, all with past results and notifications after each daily close
- A trade planner: size, stop, close-out price, overnight cost and break-even, for buys and sells
- Your trades: amount invested, profit after costs, a journal that compares your exits with the strategy's, and a live record of the signals
- Open trades: enter what you paid and get an exit notification on a sell signal or a touched stop
- Automatic support and resistance, and a summary of what the indicators show

## Use it

**In a browser:** open https://mefiostudio-lab.github.io/quadra/

**On Android:**

1. Open the [latest release](https://github.com/mefiostudio-lab/quadra/releases/latest) on your phone.
2. Download the file ending in `.apk` and open it.
3. Allow your browser to install apps when Android asks.

## Prices

Crypto, main currency pairs, gold and some US shares are live from Kraken with no account. Silver, platinum and Palantir come from Binance, and market totals from CoinGecko. The US Dollar Index and some Bitcoin pairs are calculated from Kraken prices. Other shares need your own free data key, which you add in Settings. Keep your key private. Until you add one, those markets show sample prices marked "Sample data".

Your drawings, alerts and keys stay on your own device. In the Android app, price alerts and strategy notifications also work when Quadra is closed.

Quadra shows past and current prices. It does not give financial advice and cannot place trades.

## How it is built

- `src/` is the app. `python3 tools/build.py` joins it into `web/index.html` and the page inside the Android app.
- `.github/workflows/android.yml` builds the Android app and attaches it to a release on every change to `app/`.
- `.github/workflows/pages.yml` publishes `web/` as the browser version.

### Signing

Builds use these repository secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Without them each build gets a temporary key, and a new version will not install over an older one.
