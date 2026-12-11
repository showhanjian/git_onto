[QueryItem="测试"]
PREFIX pmg: <http://example.org/pmg#>
PREFIX xsd: <http://www.w3.org/2001/XMLSchema#>

SELECT ?no ?name ?amount
WHERE {
  ?plan a pmg:ContractPlan ;
        pmg:contractAmount ?amount ;
        pmg:belongsToProject ?project .
  ?project pmg:projectNo   ?no ;
           pmg:projectName ?name .
  FILTER (?amount > "1000000"^^xsd:decimal)
}
ORDER BY DESC(?amount)