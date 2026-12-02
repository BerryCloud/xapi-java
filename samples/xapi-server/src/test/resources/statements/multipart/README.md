# Multipart request fixtures

These files are complete ASCII multipart/mixed request bodies. Tests send their
bytes unchanged with boundary `xapi-test-boundary`. The local `.gitattributes`
keeps HTTP header and boundary line endings as CRLF on every platform.

`valid-batch.multipart` is the accepted control request. Each other file changes
one aspect of a valid batch, as named by the file. Except for malformed JSON,
every rejected batch starts with a valid statement and its valid attachment, so
the tests check that rejection leaves neither statements nor attachment bytes.
The truncated fixture deliberately has no closing boundary.

Attachment content is plain ASCII so the wire messages and their declared
lengths are easy to inspect. Byte-for-byte binary round trips use generated data
in the Java tests. Signing keys and certificates are generated at test runtime.
