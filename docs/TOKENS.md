# Signing in

Every module has a **Sign in** button on its page. Signing in is the easy path; a token pasted into
the field is still there for anyone who already has one.

## Tidal

Tap **Sign in** and Mochy's own browser opens [link.tidal.com](https://link.tidal.com). Log in there,
then play any song once: the module's step line shows a code like `approve code OONFC`, and typing it
at link.tidal.com finishes the sign-in. The play after that is the first one that streams; the module
keeps the refresh token it was handed and renews the access token itself.

A refresh token can still be pasted instead (streamrip keeps one as `refresh_token`, tiddl gives one at
the end of its device login). Either way it is **a password for the account**: keep it out of anything
you share.

## Qobuz

Tap **Sign in**; a Qtide page sends you to Qobuz's own login page. When Qobuz sends you back, the
page trades the one-time code for the account token and shows it so you can copy it. Paste that token
into the **Qobuz user token** field and save. It is `X-User-Auth-Token`; the module checks it with a
`user/get` before streaming. The password never touches the Qtide page.

Some phones' in-app browsers can't load Qobuz's login page: it asks for a display at least 1024
pixels wide. If you see that, open `https://ggottes.github.io/qtide/qobuz.html` in your phone's own
browser (Chrome, Safari…), log in there, copy the token, and paste it into the field in Mochy.

The app id and signing secret are fixed in the module (nothing is scraped from the web player); a
pair you have can go in `appId:secret`.

## Deezer

Tap **Sign in**; a Qtide page asks for your Deezer email and password. It hands them to the module,
which signs in through Deezer's own `connect.deezer.com` endpoints and saves the `arl` key the
account gets, so Mochy closes the sheet with the account in. The password is only sent to Deezer's
sign-in call and is not stored. If Deezer turns the login down, the sheet closes and Mochy's toast
says why (for example *Deezer said: authenticate user failed* for a wrong password).

An `arl` from a computer still works: deezer.com → developer tools → Application → Cookies → copy
the `arl` value (about 190 characters) into the **Deezer ARL** field.

A Deezer Free account has no streaming, so the module says so instead of playing a preview. HiFi
plays FLAC; everything else plays MP3.

## Where they are kept

In the module's own storage on the phone. They are sent only to that service. **Sign out** clears them,
and removing the module deletes them with it.
