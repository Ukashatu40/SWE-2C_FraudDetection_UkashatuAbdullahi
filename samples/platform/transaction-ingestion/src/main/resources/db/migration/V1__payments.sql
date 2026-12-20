-- No column of this schema can hold a card number, an address or an IP address (ADR-018).

CREATE TABLE payment (
    transaction_id    uuid PRIMARY KEY,
    client_id         text        NOT NULL,
    channel_reference text        NOT NULL,
    content_hash      text        NOT NULL, -- keyed, because the content has a card number
    card_ref          text        NOT NULL,
    received_at       timestamptz NOT NULL,
    action            text,                 -- empty until the decision is stored
    risk_score        integer,
    decided_at        timestamptz,
    UNIQUE (client_id, channel_reference),
    CHECK ((action IS NULL) = (decided_at IS NULL))
);
CREATE INDEX payment_received_at ON payment (received_at); -- deletion after 13 months

-- Every keyed hash under which a card was seen, and the name the card has in the platform.
CREATE TABLE card_link (
    hash      text PRIMARY KEY,
    card_ref  text NOT NULL,
    last_seen date NOT NULL
);
CREATE INDEX card_link_card_ref ON card_link (card_ref); -- erasure

CREATE TABLE outbox (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic     text  NOT NULL,
    event_key text  NOT NULL,
    payload   bytea NOT NULL,
    stored_at timestamptz NOT NULL DEFAULT now()
);
