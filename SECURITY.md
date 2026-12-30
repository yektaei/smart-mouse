# Security

Smart-Mouse can move the pointer and type on another device, so security problems matter.

**Please report them privately:** on this project's GitHub page open **Security**, then **Report a vulnerability**. Do not open a public issue for them.

## Is my download genuine?
Download only from the Releases page of this project. The Android app is always signed with the same certificate (SHA-256):

`ada2a1033d8de955b207567797a2fe12741d50a395119922a87d203614fc3d25`

Android refuses an update that is signed with another key. `SHA256SUMS.txt` in each release holds the checksum of the file. On Windows compare it with `Get-FileHash Smart-Mouse.apk`.
