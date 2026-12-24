# How an app puts its own rows on GlassTV

Any app can do this, and GlassTV calls the ones that do the Glass family.

## What the app needs

A `ContentProvider` that GlassTV may read:

- Its authority is `<applicationId>.glassfamily`, and it's `exported="true"`.
- It has an intent filter with the action `com.glassfamily.action.SHARE`. GlassTV
  finds apps by that, so the class can have any name.
- It answers `query` on `content://<authority>/items` and nothing else. `insert`,
  `update` and `delete` do nothing.
- It checks who's asking every time, and answers only `com.glasstv.launcher` or
  an app signed with the same key. Everyone else gets `null`.

```xml
<provider
    android:name=".family.GlassFamilyProvider"
    android:authorities="${applicationId}.glassfamily"
    android:exported="true">
    <intent-filter>
        <action android:name="com.glassfamily.action.SHARE" />
    </intent-filter>
</provider>
```

## What it answers with

One row of the cursor for each item, with these columns:

| Column | Type | What it is |
|---|---|---|
| `row` | text | The title of the row on the TV, such as "Continue Listening". Items with the same title are in the same row. |
| `row_order` | int | Where the app's rows go among each other, lowest first. |
| `id` | text | Always the same for the same item, so GlassTV can stay on it when the row changes. |
| `title` | text | The only other one that's required. |
| `subtitle` | text | The show or the artist. |
| `art` | text | An https address. A picture 500 pixels wide or more looks right on a TV. |
| `shape` | text | `square` for albums and podcasts, `wide` for 16:9, or `poster` for 2:3. |
| `intent` | text | What OK opens: `Intent.toUri(Intent.URI_INTENT_SCHEME)`, explicit to one of your own activities. |
| `progress` | float | From 0 to 1 if it's part way through, otherwise null. It draws the line under the picture. |
| `remaining_ms` | long | How much is left, for "23 min left". |
| `updated_at` | long | When it was last played, or came out, in milliseconds. |

Items stay in the order the cursor has them in, and a row shows up to twenty.

## What GlassTV does with it

- It asks every time you come home and whenever an app is installed or updated,
  so answer quickly, with what's already on the device.
- The rows go where Glass Family is in Settings, under Home Screen. If two apps
  have a row with the same title, the app's name is added to it.
- Picking an item starts its `intent` as it is, without any flags that would hand
  out permissions. If it doesn't start, GlassTV opens the app.
- Hiding the app in GlassTV hides its rows as well.
- An app that doesn't share anything yet can still be in GlassTV's own rows for
  music and podcasts, which come from what GlassTV saw it play. Once it shares,
  its own rows take their place.

## Later versions

This is version 1. GlassTV ignores columns it doesn't know, and treats the ones
that are missing as empty, so newer and older apps keep working with each other.
