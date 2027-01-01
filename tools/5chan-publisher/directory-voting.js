import { PubsubVoter, deriveDirectoryCriteria, EIP712_SIGNATURE_TYPE, republishIntervalBuckets } from '@bitsocial/pubsub-voting';
import { createPublicClient, fallback, http, keccak256, toHex } from 'viem';
import { mainnet, baseSepolia } from 'viem/chains';
import { generatePrivateKey, privateKeyToAccount } from 'viem/accounts';
import stripJsonComments from 'strip-json-comments';

const chains = new Map([
  [mainnet.id, createPublicClient({ chain: mainnet, transport: fallback([
    'https://eth-mainnet.public.blastapi.io', 'https://mainnet.gateway.tenderly.co',
    'https://rpc.mevblocker.io', 'https://eth.drpc.org'
  ].map(url => http(url, { retryCount: 0, timeout: 10000 })), { retryCount: 1 }) })],
  [baseSepolia.id, createPublicClient({ chain: baseSepolia, transport: http('https://sepolia.base.org') })]
]);

export async function directoryOperation(client, options, send) {
  if (options.operation === 'wallet') {
    let imported;
    if (options.passToken || options.passPin) {
      const token = String(options.passToken || '').replace(/[\s-]/g, '').toUpperCase().replace(/O/g, '0').replace(/[IL]/g, '1');
      const pin = String(options.passPin || '').replace(/[\s-]/g, '');
      if (!/^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{20}$/.test(token) || !/^[0-9]{6}$/.test(pin)) throw new Error('Invalid Pass token or PIN');
      imported = keccak256(toHex('5chan-pass-code-v1:' + token + ':' + pin));
    }
    const key = imported || options.voteKey || generatePrivateKey();
    const wallet = privateKeyToAccount(key);
    if (imported || !options.voteKey) send('voteSigner', { privateKey: key });
    return { address: wallet.address };
  }
  const response = await fetch('https://raw.githubusercontent.com/bitsocialnet/lists/master/5chan-directory-criteria.jsonc');
  if (!response.ok) throw new Error('Could not load directory voting criteria');
  const allCriteria = deriveDirectoryCriteria(JSON.parse(stripJsonComments(await response.text())));
  const criteriaFor = code => /^[a-z0-9]{1,16}$/.test(code) && allCriteria
    .find(c => new RegExp('^5chan-dir-' + code + '-vote-(?:test-)?[0-9]+$').test(c.contestId));
  const helia = client.clients?.libp2pJsClients?.libp2pjs?.heliaNode;
  if (!helia) throw new Error('PKC Helia node is unavailable');
  const voter = new PubsubVoter({ helia, chains: ({ chainId }) => chains.get(chainId), nameResolvers: client.nameResolvers, dataPath: false });
  const summarize = contest => contest.tally?.ranking.filter(row => row.chainVerified && row.nameResolved !== false).map(row => ({
    publicKey: row.community.publicKey, weight: String(row.weight), chainVerified: true
  }));
  const verifiedRanking = async contest => {
    for (let attempt = 0; attempt < 20; attempt++) {
      const ranking = contest.tally?.ranking;
      if (ranking && ranking.every(row => row.chainVerified && row.nameResolved !== false)) return summarize(contest);
      await new Promise(resolve => setTimeout(resolve, 500));
    }
    throw new Error('Directory tally is still being verified');
  };
  if (options.operation === 'tallies') {
    const results = {};
    const codes = [...new Set(options.codes || [])].slice(0, 300);
    let position = 0;
    const worker = async () => {
      while (position < codes.length) {
        const code = codes[position++];
        const criteria = criteriaFor(code);
        if (!criteria || criteria.bucketChainId !== 1) continue;
        const contest = await voter.createContest({ criteria });
        let timer;
        try {
          await Promise.race([contest.update(), new Promise((_, reject) => {
            timer = setTimeout(() => reject(new Error('Contest timed out')), 20000);
          })]);
          results[code] = await verifiedRanking(contest);
        } catch (_) {
          // Preserve the last cached tally for an unavailable contest.
        } finally {
          clearTimeout(timer);
          await contest.stop().catch(() => {});
        }
      }
    };
    await Promise.all(Array.from({ length: 3 }, worker));
    return { results };
  }
  const criteria = criteriaFor(options.code);
  if (!criteria) throw new Error('No voting contest for this directory');
  const contest = await voter.createContest({ criteria });
  try {
    if (options.operation === 'vote' || options.operation === 'refreshVote') {
      if (options.operation === 'refreshVote') {
        if (!options.voteKey) throw new Error('Voting wallet is unavailable');
        const chain = chains.get(criteria.bucketChainId);
        if (!chain) throw new Error('Voting chain is unavailable');
        const head = await chain.getBlockNumber();
        const previous = BigInt(options.blockNumber);
        const bucket = BigInt(criteria.blocksPerBucket);
        if (head / bucket < previous / bucket + BigInt(republishIntervalBuckets(criteria))) {
          return { refreshed: false, blockNumber: options.blockNumber };
        }
      }
      const key = options.voteKey || generatePrivateKey();
      const wallet = privateKeyToAccount(key);
      if (!options.voteKey) send('voteSigner', { privateKey: key });
      const signer = { address: () => wallet.address, signBallot: async typedData => ({
        signature: await wallet.signTypedData(typedData), type: EIP712_SIGNATURE_TYPE
      }) };
      const eligibility = await contest.checkEligibility({ address: wallet.address });
      if (!eligibility.eligible) throw new Error(eligibility.error || 'Voting wallet is ineligible');
      const community = options.publicKey ? { publicKey: options.publicKey } : undefined;
      const vote = await voter.createContestVote({ criteria, votes: community ? [{ community, vote: 1 }] : [], signer });
      const { bundle } = await vote.publish();
      return { accepted: true, refreshed: true, blockNumber: bundle.blockNumber };
    }
    await contest.update();
    const tally = contest.tally;
    if (!tally) throw new Error('Directory tally is not available');
    return { chainId: criteria.bucketChainId, ranking: await verifiedRanking(contest) };
  } finally {
    await contest.stop().catch(() => {});
  }
}
