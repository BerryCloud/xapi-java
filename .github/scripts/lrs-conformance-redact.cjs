// Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
'use strict';

// The pinned ADL runner sends complete HTTP request traces from its child process.
// Redact the disposable credential before those messages reach the report writer.
if (process.send) {
  const send = process.send.bind(process);
  process.send = (message, ...args) => {
    const { BASIC_AUTH_USER: user, BASIC_AUTH_PASSWORD: password } = process.env;
    if (user && password) {
      const token = Buffer.from(`${user}:${password}`).toString('base64');
      const redact = value => value
        .replaceAll(password, '[redacted]')
        .replaceAll(token, '[redacted]')
        .replaceAll(encodeURIComponent(token), '[redacted]');
      if (message.action === 'data' || message.action === 'log') {
        message = { ...message, payload: redact(message.payload) };
      } else if (message.action === 'test fail') {
        message = {
          ...message,
          payload: { ...message.payload, message: redact(message.payload.message) }
        };
      }
    }
    return send(message, ...args);
  };
}
