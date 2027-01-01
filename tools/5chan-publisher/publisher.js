import { directoryOperation } from './directory-voting.js';
import { BsoResolver } from '@bitsocial/bso-resolver';
import PKC from '@pkcprotocol/pkc-js';

// This bundle runs only in the app's isolated local WebView.
let client;
let publication;
let nativePort;
let signerAddress;
let challengeFrame;
let challengeOrigin;
let challengeSession;
const pending = [];
const send = (event, data) => {
  const message = JSON.stringify({ event, ...data });
  if (nativePort) nativePort.postMessage(message); else pending.push(message);
};
window.addEventListener('message', event => {
  if (!nativePort && event.ports.length === 1 && event.source === null) {
    nativePort = event.ports[0];
    nativePort.start();
    pending.splice(0).forEach(message => nativePort.postMessage(message));
    return;
  }
  if (!challengeFrame || event.source !== challengeFrame.contentWindow || event.origin !== challengeOrigin) return;
  const data = event.data;
  if (challengeSession && data?.type === 'challengeAnswer' && data.sessionId === challengeSession && Array.isArray(data.challengeAnswers)) {
    send('iframeAnswer', { answers: data.challengeAnswers.filter(answer => typeof answer === 'string') });
  }
});
window.showChallengeFrame = url => {
  const parsed = new URL(url.replace(/\{userAddress\}/g, encodeURIComponent(signerAddress)));
  if (parsed.protocol !== 'https:' || parsed.origin === location.origin) throw new Error('Invalid challenge URL');
  challengeOrigin = parsed.origin;
  challengeSession = parsed.pathname.match(/\/iframe\/([^/]+)/)?.[1];
  challengeFrame = document.createElement('iframe');
  challengeFrame.setAttribute('sandbox', 'allow-scripts allow-forms allow-same-origin');
  challengeFrame.style.cssText = 'position:fixed;inset:0;width:100%;height:100%;border:0';
  challengeFrame.src = parsed.href;
  document.body.appendChild(challengeFrame);
};
window.hideChallengeFrame = () => { challengeFrame?.remove(); challengeFrame = undefined; };
const fail = error => send('error', { message: String(error?.message || error) });

window.startPublication = async options => {
  try {
    if (options.operation === 'wallet') {
      send('published', await directoryOperation(null, options, send));
      return;
    }
    const directory = ['vote', 'refreshVote', 'tally', 'tallies', 'wallet'].includes(options.operation);
    const votingOptions = directory ? {
      libp2pJsClientsOptions: [{ key: 'libp2pjs' }],
      nameResolvers: ['https://eth.drpc.org', 'https://rpc.mevblocker.io'].map(provider =>
        new BsoResolver({ key: 'bso-' + new URL(provider).origin, provider }))
    } : {};
    client = await PKC({ resolveAuthorNames: false, ...votingOptions });
    client.on('error', directory ? () => {} : fail);
    if (directory) {
      send('published', await directoryOperation(client, options, send));
      return;
    }
    const signer = await client.createSigner(options.privateKey ? { type: 'ed25519', privateKey: options.privateKey } : undefined);
    signerAddress = signer.address;
    if (!options.privateKey) send('signer', { privateKey: signer.privateKey });
    const { privateKey, operation, ...fields } = options;
    publication = operation === 'edit'
      ? await client.createCommentEdit({ ...fields, signer })
      : await client.createComment({ ...fields, signer });
    publication.on('error', fail);
    publication.on('challenge', challenge => send('challenge', { challenges: challenge.challenges }));
    publication.on('challengeverification', (verification, comment) => {
      if (!verification.challengeSuccess) {
        send('error', { message: JSON.stringify(verification.challengeErrors || 'Challenge rejected') });
        return;
      }
      if (operation === 'edit') { send('published', { accepted: true }); return; }
      send('published', { cid: comment?.cid, number: comment?.number, pendingApproval: comment?.pendingApproval,
        entry: comment && { comment: comment.raw.comment, commentUpdate: comment.raw.commentUpdateFromChallengeVerification } });
    });
    await publication.publish();
  } catch (error) { fail(error); }
};

window.answerPublication = async answers => {
  try { await publication.publishChallengeAnswers({ challengeAnswers: answers }); }
  catch (error) { fail(error); }
};

window.stopPublication = async () => {
  try { await publication?.stop(); await client?.destroy(); } catch (_) {}
};

