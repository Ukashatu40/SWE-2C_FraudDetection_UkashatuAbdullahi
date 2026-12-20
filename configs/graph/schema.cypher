// Generated from schema.yaml by samples/graph/generate_graph_docs.py. Do not edit by hand.
CREATE CONSTRAINT card_key IF NOT EXISTS FOR (n:Card) REQUIRE n.card_hash IS UNIQUE;
CREATE CONSTRAINT account_key IF NOT EXISTS FOR (n:Account) REQUIRE n.account_id IS UNIQUE;
CREATE CONSTRAINT customer_key IF NOT EXISTS FOR (n:Customer) REQUIRE n.customer_hash IS UNIQUE;
CREATE CONSTRAINT device_key IF NOT EXISTS FOR (n:Device) REQUIRE n.device_fingerprint IS UNIQUE;
CREATE CONSTRAINT ipaddress_key IF NOT EXISTS FOR (n:IPAddress) REQUIRE n.ip_hash IS UNIQUE;
CREATE CONSTRAINT phonenumber_key IF NOT EXISTS FOR (n:PhoneNumber) REQUIRE n.phone_hash IS UNIQUE;
CREATE CONSTRAINT email_key IF NOT EXISTS FOR (n:Email) REQUIRE n.email_hash IS UNIQUE;
CREATE CONSTRAINT physicaladdress_key IF NOT EXISTS FOR (n:PhysicalAddress) REQUIRE n.address_hash IS UNIQUE;
CREATE CONSTRAINT merchant_key IF NOT EXISTS FOR (n:Merchant) REQUIRE n.merchant_id IS UNIQUE;
CREATE CONSTRAINT consumeroffset_key IF NOT EXISTS FOR (n:ConsumerOffset) REQUIRE n.id IS UNIQUE;
CREATE FULLTEXT INDEX merchant_name IF NOT EXISTS FOR (n:Merchant) ON EACH [n.name];
CREATE INDEX transacted_last IF NOT EXISTS FOR ()-[r:TRANSACTED_WITH]-() ON (r.timestamp);
CREATE INDEX device_last IF NOT EXISTS FOR ()-[r:SHARED_DEVICE]-() ON (r.last_shared_at);
CREATE INDEX address_last IF NOT EXISTS FOR ()-[r:SHARED_ADDRESS]-() ON (r.last_at);
CREATE INDEX beneficiary_last IF NOT EXISTS FOR ()-[r:SAME_BENEFICIARY]-() ON (r.last_at);
CREATE INDEX ip_last IF NOT EXISTS FOR ()-[r:USED_IP]-() ON (r.timestamp);
