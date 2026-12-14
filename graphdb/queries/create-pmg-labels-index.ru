PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
PREFIX : <http://www.ontotext.com/graphdb/similarity/>
PREFIX similarity-index: <http://www.ontotext.com/graphdb/similarity/instance/>

INSERT {
  similarity-index:pmg_labels :createIndex "-termweight idf" ;
                               :documentID ?documentID .
  ?documentID :documentText ?documentText .
}
WHERE {
  SELECT ?documentID (GROUP_CONCAT(DISTINCT STR(?t); SEPARATOR=" ") AS ?documentText)
  WHERE {
    { ?documentID rdfs:label ?t }
    UNION { ?documentID skos:altLabel ?t }
    UNION { ?documentID skos:definition ?t }
    UNION { ?documentID skos:notation ?t }
    FILTER(isLiteral(?t))
  }
  GROUP BY ?documentID
}
